//! Canvas beside the portal's sidebar (desktop only).
//!
//! Canvas refuses to be framed by other sites, so it can't be an iframe in the
//! portal. It is a second webview laid over the portal's content area instead:
//! the portal's /app/canvas page leaves room, reports where that room is, and
//! hides the pane when it goes away. The pane stays loaded while hidden, so
//! coming back to Canvas is immediate.
//!
//! It shares the app's cookies (the student's Microsoft and Canvas sign-ins),
//! but holds a remote site: only the portal's own webview may use commands.

use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, Ordering};

use serde::Deserialize;
use tauri::webview::{PageLoadEvent, WebviewBuilder};
use tauri::{AppHandle, LogicalPosition, LogicalSize, Manager, Rect, Url, Webview, WebviewUrl};

use crate::{MAIN, links};

pub const PANE: &str = "canvas";

/// The room the portal left for Canvas, in CSS pixels of its window.
#[derive(Clone, Copy, Debug, Deserialize, PartialEq)]
pub struct Bounds {
  x: f64,
  y: f64,
  width: f64,
  height: f64,
  /// The visible height of the portal's page (`innerHeight`).
  viewport: f64,
}

impl Bounds {
  /// Whole, positive and finite, or nothing to show.
  fn usable(self) -> Option<Self> {
    let all = [self.x, self.y, self.width, self.height, self.viewport];
    (all.iter().all(|n| n.is_finite() && *n >= 0.0) && self.width >= 1.0 && self.height >= 1.0).then_some(self)
  }
}

/// How far down the page's top edge is from where child webviews are measured.
/// macOS measures them from the top of the window, and starts the portal's
/// page below the title bar that covers it: the difference in height is the
/// title bar. Zero in full screen, which has none.
#[cfg(target_os = "macos")]
fn title_bar(pane: &Webview, viewport: f64) -> f64 {
  let window = pane.window();
  match (window.inner_size(), window.scale_factor()) {
    (Ok(inner), Ok(scale)) => (f64::from(inner.height) / scale - viewport).clamp(0.0, 60.0),
    _ => 0.0,
  }
}
#[cfg(not(target_os = "macos"))]
fn title_bar(_pane: &Webview, _viewport: f64) -> f64 {
  0.0
}

impl From<Bounds> for Rect {
  fn from(b: Bounds) -> Self {
    Rect { position: LogicalPosition::new(b.x, b.y).into(), size: LogicalSize::new(b.width, b.height).into() }
  }
}

/// Where the portal wants the pane; `None` while another page is showing.
static WANTED: Mutex<Option<Bounds>> = Mutex::new(None);
/// A page has finished loading, so there is something to show but white.
static READY: AtomicBool = AtomicBool::new(false);
static LOADING: AtomicBool = AtomicBool::new(false);
/// One creation at a time (the warm-up and the page can ask together).
static CREATING: tauri::async_runtime::Mutex<()> = tauri::async_runtime::Mutex::const_new(());

/// Shows the pane where it's wanted, or hides it.
fn place(pane: &Webview) {
  let wanted = *WANTED.lock().unwrap();
  let result = match wanted {
    Some(mut b) if READY.load(Ordering::SeqCst) => {
      b.y += title_bar(pane, b.viewport);
      pane.set_bounds(b.into()).and_then(|_| pane.show())
    }
    _ => pane.hide(),
  };
  if let Err(e) = result {
    log::warn!("canvas pane: {e}");
  }
}

/// Tells the portal's Canvas page whether the pane is loading.
fn announce(app: &AppHandle, loading: bool) {
  LOADING.store(loading, Ordering::SeqCst);
  if let Some(main) = app.get_webview(MAIN) {
    let _ = main.eval(format!("window.dispatchEvent(new CustomEvent('ahs:canvas',{{detail:{{loading:{loading}}}}}))"));
  }
}

/// The pane, created (hidden) at `start` if there isn't one. True if it was created.
async fn ensure(app: &AppHandle, start: Url) -> Result<(Webview, bool), String> {
  let _one = CREATING.lock().await;
  if let Some(pane) = app.get_webview(PANE) {
    return Ok((pane, false));
  }
  READY.store(false, Ordering::SeqCst);
  let window = app.get_window(MAIN).ok_or("no window")?;
  let (nav, popup, load) = (app.clone(), app.clone(), app.clone());
  let builder = WebviewBuilder::new(PANE, WebviewUrl::External(start))
    .initialization_script(crate::canvas_script(true))
    .on_navigation(move |url| crate::allow_navigation(&nav, url, PANE))
    .on_new_window(move |url, _| {
      crate::open_new_window(&popup, url, PANE);
      tauri::webview::NewWindowResponse::Deny
    })
    .on_page_load(move |pane, payload| {
      let started = payload.event() == PageLoadEvent::Started;
      if started && links::left_app(payload.url(), None) {
        crate::open_with_system(&load, payload.url());
        let _ = pane.eval("history.back()");
        return;
      }
      if !started && payload.url().scheme() == "https" && !READY.swap(true, Ordering::SeqCst) {
        place(&pane);
      }
      announce(&load, started);
    })
    .on_download(crate::on_download);
  let size = WANTED.lock().unwrap().unwrap_or(Bounds { x: 0.0, y: 0.0, width: 1000.0, height: 700.0, viewport: 700.0 });
  let pane = window
    .add_child(builder, LogicalPosition::new(size.x, size.y), LogicalSize::new(size.width, size.height))
    .map_err(|e| e.to_string())?;
  LOADING.store(true, Ordering::SeqCst);
  place(&pane);
  Ok((pane, true))
}

/// Loads `url` in the pane, creating it if needed.
pub async fn load(app: &AppHandle, url: Url) -> Result<(), String> {
  let (pane, created) = ensure(app, url.clone()).await?;
  if created { Ok(()) } else { pane.navigate(url).map_err(|e| e.to_string()) }
}

/// Ends the pane and what it was showing (sign-out).
pub fn close(app: &AppHandle) {
  *WANTED.lock().unwrap() = None;
  READY.store(false, Ordering::SeqCst);
  if let Some(pane) = app.get_webview(PANE)
    && let Err(e) = pane.close()
  {
    log::warn!("could not close the canvas pane: {e}");
  }
}

fn canvas_page(path: &str) -> Result<Url, String> {
  let url = Url::parse(links::CANVAS_ORIGIN).expect("static origin").join(path).map_err(|e| e.to_string())?;
  if path.starts_with('/') && links::is_canvas(&url) { Ok(url) } else { Err(format!("not a Canvas path: {path}")) }
}

/// Shows Canvas at `bounds`: at `path` if given, otherwise wherever it was.
/// Answers whether it is still loading.
#[tauri::command]
pub async fn canvas_pane_show(app: AppHandle, bounds: Bounds, path: Option<String>) -> Result<bool, String> {
  let target = path.as_deref().map(canvas_page).transpose()?;
  *WANTED.lock().unwrap() = bounds.usable();
  let start = target.clone().unwrap_or_else(|| canvas_page("/").expect("static path"));
  let (pane, created) = ensure(&app, start).await?;
  if !created && let Some(url) = target {
    LOADING.store(true, Ordering::SeqCst);
    pane.navigate(url).map_err(|e| e.to_string())?;
  }
  place(&pane);
  Ok(LOADING.load(Ordering::SeqCst))
}

/// Moves the pane, or hides it (`bounds` null): the portal is showing another
/// page, or a menu or dialog the pane would cover.
#[tauri::command]
pub async fn canvas_pane_bounds(app: AppHandle, bounds: Option<Bounds>) -> Result<(), String> {
  *WANTED.lock().unwrap() = bounds.and_then(Bounds::usable);
  if let Some(pane) = app.get_webview(PANE) {
    place(&pane);
  }
  Ok(())
}

/// Loads Canvas out of sight, so it is ready when the student opens it.
#[tauri::command]
pub async fn canvas_pane_warm(app: AppHandle) -> Result<(), String> {
  ensure(&app, canvas_page("/")?).await.map(|_| ())
}

/// The toolbar above the pane: `back`, `forward`, `reload` or `home`.
#[tauri::command]
pub async fn canvas_pane_go(app: AppHandle, to: String) -> Result<(), String> {
  let Some(pane) = app.get_webview(PANE) else { return Ok(()) };
  match to.as_str() {
    "back" => pane.eval("history.back()"),
    "forward" => pane.eval("history.forward()"),
    "reload" => pane.eval("location.reload()"),
    "home" => pane.navigate(canvas_page("/")?),
    other => return Err(format!("unknown: {other}")),
  }
  .map_err(|e| e.to_string())
}

#[cfg(test)]
mod tests {
  use super::*;

  #[test]
  fn only_canvas_paths_open_in_the_pane() {
    assert_eq!(canvas_page("/courses/1?x=2").unwrap().as_str(), "https://american-heritage.instructure.com/courses/1?x=2");
    for bad in ["//evil.example/x", "https://evil.example/", "courses/1", "", "javascript:alert(1)", "/\\evil.example"] {
      assert!(canvas_page(bad).is_err(), "{bad}");
    }
  }

  #[test]
  fn unusable_bounds_hide_the_pane() {
    let b = |x, y, width, height| Bounds { x, y, width, height, viewport: 800.0 };
    assert!(b(240.0, 100.0, 960.0, 700.0).usable().is_some());
    for bad in [b(0.0, 0.0, 0.0, 700.0), b(-5.0, 0.0, 10.0, 10.0), b(f64::NAN, 0.0, 10.0, 10.0), b(0.0, 0.0, f64::INFINITY, 10.0)] {
      assert!(bad.usable().is_none(), "{bad:?}");
    }
  }
}
