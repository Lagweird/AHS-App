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
use std::time::{Duration, Instant};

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

/// Signing in to Canvas is a dozen redirects through Instructure and Microsoft,
/// and opening another page part way starts it over. So while it runs, the page
/// asked for waits in `next`, and the pane stays hidden unless it needs the student.
#[derive(Clone, Copy, Debug, PartialEq)]
enum Phase {
  /// Loading its first page, or on its way through sign-in.
  SigningIn,
  /// Stopped at a sign-in page with something to fill in or press.
  NeedsStudent,
  SignedIn,
}
struct Session {
  phase: Phase,
  since: Option<Instant>,
  /// Canvas has asked for a sign-in, so its next page means it's done.
  asked: bool,
  /// Already started over once after Instructure gave up.
  retried: bool,
  next: Option<Url>,
  /// Counts page loads, to notice that a page has been left.
  loads: u64,
}
static SESSION: Mutex<Session> = Mutex::new(Session { phase: Phase::SigningIn, since: None, asked: false, retried: false, next: None, loads: 0 });
/// A sign-in that has run this long is stuck.
const STUCK: Duration = Duration::from_secs(60);

impl Session {
  fn start(&mut self) {
    (self.phase, self.since) = (Phase::SigningIn, Some(Instant::now()));
    (self.asked, self.retried) = (false, false);
  }
  /// Something is under way that a new page would interrupt.
  fn busy(&self) -> bool {
    match self.phase {
      Phase::SigningIn => self.since.is_some_and(|t| t.elapsed() < STUCK),
      Phase::NeedsStudent => true,
      Phase::SignedIn => false,
    }
  }
  /// Follows a navigation. Answers the waiting page, to open in place of `url`.
  fn navigating(&mut self, url: &Url) -> Option<Url> {
    if links::is_canvas_sign_in(url) || links::is_canvas_login_picker(url) {
      if self.phase == Phase::SignedIn {
        self.start();
      }
      self.asked = true;
    } else if links::is_canvas(url) && self.asked {
      (self.phase, self.asked) = (Phase::SignedIn, false);
      return self.next.take().filter(|next| next != url);
    }
    None
  }
}

/// 'failed' when Instructure's sign-in gave up; otherwise true when a sign-in
/// page is waiting for someone, not passing through.
const SIGN_IN_PAGE: &str = "/(^|\\.)login\\.instructure\\.com$/.test(location.hostname) && /request failure|log in again/i.test(document.body?.innerText || '') ? JSON.stringify('failed') : [...document.querySelectorAll('input:not([type=hidden]),button,a[href],[role=button]')].some(e => e.getClientRects().length > 0 && getComputedStyle(e).visibility !== 'hidden')";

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

/// Shows the pane once there's a Canvas page in it, or a sign-in page that
/// needs the student. Sign-in pages only passing through are blank.
fn page_loaded(app: &AppHandle, pane: &Webview, url: &Url, started: bool) {
  let (phase, load) = {
    let mut s = SESSION.lock().unwrap();
    if started {
      s.loads += 1;
      if links::is_canvas(url) && !links::is_canvas_sign_in(url) {
        (s.phase, s.asked) = (Phase::SignedIn, false);
      }
    }
    (s.phase, s.loads)
  };
  match phase {
    Phase::SigningIn => {
      announce(app, true);
      if !started {
        watch_sign_in_page(app.clone(), pane.clone(), load);
      }
    }
    Phase::NeedsStudent => announce(app, started),
    Phase::SignedIn => {
      announce(app, started);
      if !started {
        READY.store(true, Ordering::SeqCst);
        place(pane);
      } else if !READY.load(Ordering::SeqCst) {
        // Its last image can be seconds away; the page is readable before that.
        let pane = pane.clone();
        tauri::async_runtime::spawn(async move {
          tokio::time::sleep(Duration::from_millis(900)).await;
          if still(load, Phase::SignedIn) {
            READY.store(true, Ordering::SeqCst);
            place(&pane);
          }
        });
      }
    }
  }
}

/// Still on page load `load`, in `phase`?
fn still(load: u64, phase: Phase) -> bool {
  let s = SESSION.lock().unwrap();
  s.loads == load && s.phase == phase
}

fn watch_sign_in_page(app: AppHandle, pane: Webview, load: u64) {
  tauri::async_runtime::spawn(async move {
    let from = Instant::now();
    let mut seen = 0;
    while seen < 4 && from.elapsed() < Duration::from_secs(15) {
      tokio::time::sleep(Duration::from_millis(400)).await;
      if !still(load, Phase::SigningIn) {
        return;
      }
      let page = crate::reader::ask(&pane, SIGN_IN_PAGE.into()).await;
      // The first sign-in after the app starts fails at Instructure every
      // time, and the same sign-in works straight after.
      if page == Some("failed".into()) && crate::MICROSOFT.load(Ordering::SeqCst) {
        let first = !std::mem::replace(&mut SESSION.lock().unwrap().retried, true);
        if first {
          let _ = pane.navigate(Url::parse(links::CANVAS_SCHOOL_LOGIN).expect("static url"));
          return;
        }
      }
      seen = if page.is_some_and(|p| p != false) { seen + 1 } else { 0 };
    }
    {
      let mut s = SESSION.lock().unwrap();
      if s.loads != load || s.phase != Phase::SigningIn {
        return;
      }
      s.phase = Phase::NeedsStudent;
    }
    READY.store(true, Ordering::SeqCst);
    announce(&app, false);
    place(&pane);
  });
}

/// The pane, created (hidden) at `start` if there isn't one. True if it was created.
async fn ensure(app: &AppHandle, start: Url) -> Result<(Webview, bool), String> {
  let _one = CREATING.lock().await;
  if let Some(pane) = app.get_webview(PANE) {
    return Ok((pane, false));
  }
  READY.store(false, Ordering::SeqCst);
  SESSION.lock().unwrap().start();
  let window = app.get_window(MAIN).ok_or("no window")?;
  let (nav, popup, load) = (app.clone(), app.clone(), app.clone());
  let builder = WebviewBuilder::new(PANE, WebviewUrl::External(start))
    .initialization_script(crate::canvas_script(true))
    .on_navigation(move |url| {
      let next = {
        let mut s = SESSION.lock().unwrap();
        let next = s.navigating(url);
        if s.phase == Phase::SigningIn {
          READY.store(false, Ordering::SeqCst);
        }
        next
      };
      let allowed = crate::allow_navigation(&nav, url, PANE);
      match next {
        Some(next) if allowed => {
          let app = nav.clone();
          tauri::async_runtime::spawn(async move {
            if let Some(pane) = app.get_webview(PANE) {
              let _ = pane.navigate(next);
            }
          });
          false
        }
        _ => allowed,
      }
    })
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
      page_loaded(&load, &pane, payload.url(), started);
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

/// Starts signing in at `login`, unless a sign-in is already on its way.
pub async fn sign_in(app: &AppHandle, login: Url) -> Result<(), String> {
  let (pane, created) = ensure(app, login.clone()).await?;
  {
    let mut s = SESSION.lock().unwrap();
    if created || (s.phase == Phase::SigningIn && s.busy()) {
      return Ok(());
    }
    s.start();
  }
  READY.store(false, Ordering::SeqCst);
  pane.navigate(login).map_err(|e| e.to_string())
}

/// Gets Canvas signed in without showing anything, for a page of ours that
/// needs it. False when it can't: no Microsoft sign-in to use, or Canvas or
/// Microsoft wants the student.
pub async fn sign_in_quietly(app: &AppHandle) -> bool {
  if !crate::MICROSOFT.load(Ordering::SeqCst) {
    return false;
  }
  // Calls made together share one sign-in; after a failed one, don't keep trying.
  static LAST: Mutex<Option<Instant>> = Mutex::new(None);
  static ONE: tauri::async_runtime::Mutex<()> = tauri::async_runtime::Mutex::const_new(());
  let asked = Instant::now();
  let _one = ONE.lock().await;
  if LAST.lock().unwrap().is_some_and(|t| t > asked) {
    return SESSION.lock().unwrap().phase == Phase::SignedIn;
  }
  let running = app.get_webview(PANE).is_some() && SESSION.lock().unwrap().busy();
  if !running {
    if LAST.lock().unwrap().is_some_and(|t| t.elapsed() < Duration::from_secs(30)) {
      return false;
    }
    let login = Url::parse(links::CANVAS_SCHOOL_LOGIN).expect("static url");
    if let Err(e) = sign_in(app, login).await {
      log::warn!("canvas sign-in: {e}");
      return false;
    }
  }
  let from = Instant::now();
  let mut phase = Phase::SigningIn;
  while phase == Phase::SigningIn && from.elapsed() < STUCK {
    tokio::time::sleep(Duration::from_millis(100)).await;
    phase = SESSION.lock().unwrap().phase;
  }
  *LAST.lock().unwrap() = Some(Instant::now());
  phase == Phase::SignedIn
}

/// Ends the pane and what it was showing (sign-out).
pub fn close(app: &AppHandle) {
  *WANTED.lock().unwrap() = None;
  SESSION.lock().unwrap().next = None;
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
    {
      let mut s = SESSION.lock().unwrap();
      if s.busy() {
        s.next = Some(url);
        drop(s);
        place(&pane);
        return Ok(LOADING.load(Ordering::SeqCst));
      }
    }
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
  fn a_page_asked_for_during_sign_in_waits_for_it() {
    let u = |p: &str| Url::parse(p).unwrap();
    let mut s = Session { phase: Phase::SigningIn, since: None, asked: false, retried: false, next: None, loads: 0 };
    s.start();
    assert_eq!(s.navigating(&canvas_page("/").unwrap()), None);
    assert!(s.busy());
    s.next = Some(canvas_page("/courses/5").unwrap());
    for step in [
      "https://american-heritage.instructure.com/login",
      "https://iad.login.instructure.com/discovery/x",
      "https://sso.canvaslms.com/SAML2/Login?SAMLRequest=x",
      "https://american-heritage.instructure.com/SAML2/Login?SAMLRequest=x",
      "https://login.microsoftonline.com/x/saml2",
      "https://american-heritage.instructure.com/login/oauth2/callback?code=x",
    ] {
      assert_eq!(s.navigating(&u(step)), None, "{step}");
      assert_eq!(s.phase, Phase::SigningIn, "{step}");
    }
    assert_eq!(s.navigating(&canvas_page("/").unwrap()), canvas_page("/courses/5").ok());
    assert_eq!((s.phase, s.busy()), (Phase::SignedIn, false));
    // Signed out later: Canvas sends its pages back to the login.
    s.navigating(&canvas_page("/login").unwrap());
    assert_eq!(s.phase, Phase::SigningIn);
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
