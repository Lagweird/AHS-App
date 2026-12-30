//! The native shell around the portal. The portal itself (web/) is built
//! unchanged; everything app-specific lives here: the window, link handling,
//! Microsoft sign-in, downloads, the school's Canvas inside the app
//! (canvas.js, canvas.rs) and OS notifications.

mod canvas;
mod links;
#[cfg(desktop)]
mod pane;
#[cfg(desktop)]
mod reader;

use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

use links::Nav;
use tauri::webview::{NewWindowResponse, PageLoadEvent};
use tauri::{AppHandle, Manager, Url, WebviewUrl, WebviewWindow, WebviewWindowBuilder};
use tauri_plugin_deep_link::DeepLinkExt;
use tauri_plugin_opener::OpenerExt;

pub(crate) const MAIN: &str = "main";

/// The portal's own webview. (On desktop the window can also hold the Canvas
/// pane, and Tauri's `get_webview_window` answers `None` for such windows.)
#[cfg(desktop)]
pub(crate) fn main_webview(app: &AppHandle) -> Option<tauri::Webview> {
  app.get_webview(MAIN)
}
#[cfg(mobile)]
pub(crate) fn main_webview(app: &AppHandle) -> Option<WebviewWindow> {
  app.get_webview_window(MAIN)
}

/// Opens a link with the system (browser, mail, phone). Called by bridge.js.
#[tauri::command]
fn open_external(app: AppHandle, url: String) -> Result<(), String> {
  let parsed = Url::parse(&url).map_err(|e| e.to_string())?;
  if !links::is_system_scheme(&parsed) {
    return Err(format!("not opening {}: unsupported scheme", parsed.scheme()));
  }
  open_with_system(&app, &parsed);
  Ok(())
}

/// Always off the calling thread: the webview hooks below run on Android's UI
/// thread, and the opener plugin waits for that same thread to answer, so a
/// direct call there freezes the app (an ANR the first time this was tried).
pub(crate) fn open_with_system(app: &AppHandle, url: &Url) {
  let (app, url) = (app.clone(), url.clone());
  tauri::async_runtime::spawn_blocking(move || {
    if let Err(e) = app.opener().open_url(url.as_str(), None::<&str>) {
      log::warn!("could not open {url}: {e}");
    }
  });
}

/// Shows the app's system notification for a portal notification (the
/// portal's notification feed calls this for new rows). Skipped on desktop
/// while the window is in front, where the bell already shows it.
#[tauri::command]
async fn notify(app: AppHandle, title: String, body: String) -> Result<(), String> {
  use tauri_plugin_notification::{NotificationExt, PermissionState};

  #[cfg(desktop)]
  if let Some(w) = app.get_window(MAIN) {
    let in_front = w.is_focused().unwrap_or(false) && w.is_visible().unwrap_or(false) && !w.is_minimized().unwrap_or(true);
    if in_front {
      return Ok(());
    }
  }
  let clip = |s: String, n: usize| s.chars().take(n).collect::<String>();
  let notifications = app.notification();
  if notifications.permission_state().map_err(|e| e.to_string())? != PermissionState::Granted
    && notifications.request_permission().map_err(|e| e.to_string())? != PermissionState::Granted
  {
    return Ok(());
  }
  notifications
    .builder()
    .title(clip(title, 120))
    .body(clip(body, 400))
    .show()
    .map_err(|e| e.to_string())
}

// ---------------------------------------------------------------------------
// Canvas sign-in
//
// The window signs in to Canvas through Canvas's own Microsoft login, which
// completes without typing because the app's Microsoft sign-in happened in the
// same window. The shell remembers that the app was signed in with Microsoft
// (a marker file, so it survives restarts) to skip Instructure's login picker.
// ---------------------------------------------------------------------------

pub(crate) static MICROSOFT: AtomicBool = AtomicBool::new(false);
const MICROSOFT_MARKER: &str = "signed-in-with-microsoft";

fn marker_path(app: &AppHandle) -> Option<std::path::PathBuf> {
  app.path().app_config_dir().ok().map(|d| d.join(MICROSOFT_MARKER))
}

fn set_microsoft(app: &AppHandle, on: bool) {
  if MICROSOFT.swap(on, Ordering::SeqCst) == on {
    return;
  }
  let Some(path) = marker_path(app) else { return };
  let result = if on {
    std::fs::create_dir_all(path.parent().expect("config dir")).and_then(|_| std::fs::write(&path, b""))
  } else {
    std::fs::remove_file(&path).or_else(|e| if e.kind() == std::io::ErrorKind::NotFound { Ok(()) } else { Err(e) })
  };
  if let Err(e) = result {
    log::warn!("could not update the sign-in marker: {e}");
  }
}

/// A portal page finishing an OAuth sign-in (`/auth/callback?code=…`). The
/// portal's only OAuth sign-in is Microsoft; families use an emailed code.
fn is_oauth_return(url: &Url, dev: Option<&Url>) -> bool {
  links::is_portal(url, dev) && url.path() == "/auth/callback" && url.query_pairs().any(|(k, _)| k == "code")
}

/// Whether Canvas's login picker may be skipped to the school-email login
/// now: at most three times a minute. If Canvas still isn't signed in after
/// Microsoft, the picker shows instead of looping (Microsoft blocks a client
/// that signs in repeatedly: AADSTS50196).
fn may_skip_picker(url: &Url) -> bool {
  static RECENT: Mutex<Vec<Instant>> = Mutex::new(Vec::new());
  if !MICROSOFT.load(Ordering::SeqCst) || !links::is_canvas_login_picker(url) {
    return MICROSOFT.load(Ordering::SeqCst);
  }
  let mut recent = RECENT.lock().unwrap();
  recent.retain(|t| t.elapsed() < Duration::from_secs(60));
  if recent.len() >= 3 {
    log::warn!("Canvas keeps asking to sign in; showing its login picker");
    return false;
  }
  recent.push(Instant::now());
  true
}

/// Where to go once `canvas_sign_in` has signed the window in to Canvas.
static AFTER_CANVAS_SIGN_IN: Mutex<Option<(String, Instant)>> = Mutex::new(None);

/// Signs the window in to Canvas (through Microsoft when the app was signed in
/// with Microsoft), then shows portal page `back`, or the Canvas dashboard.
#[tauri::command]
fn canvas_sign_in(app: AppHandle, back: Option<String>) -> Result<(), String> {
  let dev = dev_origin(&app);
  let back = back.filter(|b| links::portal_url(b, dev.as_ref()).is_some());
  *AFTER_CANVAS_SIGN_IN.lock().unwrap() = back.map(|b| (b, Instant::now()));
  let login = if MICROSOFT.load(Ordering::SeqCst) {
    links::CANVAS_SCHOOL_LOGIN.to_string()
  } else {
    format!("{}/login", links::CANVAS_ORIGIN)
  };
  let login = Url::parse(&login).map_err(|e| e.to_string())?;
  // Desktop: sign in inside the Canvas pane, with the sidebar still there.
  #[cfg(desktop)]
  {
    route_portal(&app, "/app/canvas");
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
      if let Err(e) = pane::sign_in(&app, login).await {
        log::warn!("canvas sign-in: {e}");
      }
    });
  }
  #[cfg(mobile)]
  navigate_main(&app, login);
  Ok(())
}

/// The first Canvas page after signing in, if `canvas_sign_in` asked to go
/// back to the portal afterwards.
fn take_after_sign_in(url: &Url) -> Option<String> {
  if !links::is_canvas(url) || links::is_canvas_sign_in(url) {
    return None;
  }
  let mut pending = AFTER_CANVAS_SIGN_IN.lock().unwrap();
  match pending.take() {
    Some((back, at)) if at.elapsed() < Duration::from_secs(300) => Some(back),
    _ => None,
  }
}

/// Signs the app's window out of Canvas and Microsoft (their cookies), so the
/// next person to sign in on this device doesn't land in the previous
/// student's Canvas or Microsoft account. The portal calls it on sign-out.
#[tauri::command]
async fn canvas_sign_out(app: AppHandle) -> Result<(), String> {
  set_microsoft(&app, false);
  *AFTER_CANVAS_SIGN_IN.lock().unwrap() = None;
  #[cfg(desktop)]
  {
    pane::close(&app);
    reader::close(&app);
  }
  let origins = [&[links::CANVAS_ORIGIN], links::CANVAS_SIGN_IN_ORIGINS, links::MICROSOFT_COOKIE_ORIGINS].concat();
  delete_cookies(&app, origins).await
}

pub(crate) async fn delete_cookies(app: &AppHandle, origins: Vec<&'static str>) -> Result<(), String> {
  let Some(window) = main_webview(app) else { return Ok(()) };
  // Off the async runtime: reading cookies waits on the UI thread (and
  // deadlocks WebView2 if called from it).
  tauri::async_runtime::spawn_blocking(move || {
    for origin in origins {
      let cookies = window.cookies_for_url(Url::parse(origin).expect("static origin")).map_err(|e| e.to_string())?;
      for cookie in cookies {
        // Apple only deletes a cookie whose domain matches to the letter, and
        // on the way there the leading dot of ".login.microsoftonline.com" is
        // dropped. Two dots leave the one that's needed; delete both kinds.
        #[cfg(target_vendor = "apple")]
        if let Some(domain) = cookie.domain().map(|d| format!("..{d}")) {
          let mut dotted = cookie.clone();
          dotted.set_domain(domain);
          let _ = window.delete_cookie(dotted);
        }
        if let Err(e) = window.delete_cookie(cookie) {
          log::warn!("could not delete a cookie for {origin}: {e}");
        }
      }
      let left = window.cookies_for_url(Url::parse(origin).expect("static origin")).map_or(0, |c| c.len());
      if left > 0 {
        log::warn!("{left} cookies for {origin} are still there after signing out");
      }
    }
    Ok(())
  })
  .await
  .map_err(|e| e.to_string())?
}

/// The Next.js dev server's origin during `tauri dev`; `None` in bundled builds.
fn dev_origin(app: &AppHandle) -> Option<Url> {
  if tauri::is_dev() {
    app.config().build.dev_url.clone()
  } else {
    None
  }
}

/// Loads `url` in the app window.
fn navigate_main(app: &AppHandle, url: Url) {
  let app = app.clone();
  tauri::async_runtime::spawn(async move {
    if let Some(w) = main_webview(&app) {
      let _ = w.navigate(url);
    }
  });
}

/// Shows a portal page in the app window: a Canvas page the portal replaces,
/// a Canvas page's request to go back to the app, or the end of sign-in.
fn show_portal(app: &AppHandle, path: &str, dev: Option<&Url>) {
  match links::portal_url(path, dev) {
    Some(url) => {
      if is_oauth_return(&url, dev) {
        set_microsoft(app, true);
      }
      navigate_main(app, url)
    }
    None => log::warn!("not a portal path: {path}"),
  }
}

/// Shows portal page `path` without reloading the portal: its own router goes
/// there (ShellBridge in the portal's layout). Falls back to loading the page
/// when the portal isn't what the window shows, or predates ShellBridge.
#[cfg(desktop)]
pub(crate) fn route_portal(app: &AppHandle, path: &str) {
  let dev = dev_origin(app);
  let Some(url) = links::portal_url(path, dev.as_ref()) else {
    log::warn!("not a portal path: {path}");
    return;
  };
  let (app, path) = (app.clone(), path.to_string());
  // Off the calling thread: reading the page's address waits on the UI thread.
  tauri::async_runtime::spawn_blocking(move || {
    let Some(main) = main_webview(&app) else { return };
    let showing_portal = main.url().is_ok_and(|u| links::is_portal(&u, dev.as_ref()));
    let quoted = serde_json::to_string(&path).expect("a string");
    let routed = showing_portal
      && main
        .eval(format!(
          "window.__AHS_SHELL_BRIDGE__ ? window.dispatchEvent(new CustomEvent('ahs:navigate',{{detail:{quoted}}})) : location.assign({quoted})"
        ))
        .is_ok();
    if !routed {
      let _ = main.navigate(url);
    }
  });
}

/// The init script for Canvas pages, with its host and the seal filled in.
/// `in_pane`: beside the portal's sidebar, so without the bar back to the app.
pub(crate) fn canvas_script(in_pane: bool) -> String {
  use base64::Engine;
  let seal = base64::engine::general_purpose::STANDARD.encode(include_bytes!("patriot-96.png"));
  include_str!("canvas.js").replace("__CANVAS_HOST__", links::CANVAS_HOST).replace("__PATRIOT_PNG__", &seal).replace("__IN_PANE__", if in_pane { "true" } else { "false" })
}

/// Where `label`'s webview goes for a portal page.
fn send_to_portal(app: &AppHandle, path: &str, label: &str) {
  #[cfg(desktop)]
  if label != MAIN {
    return route_portal(app, path);
  }
  let _ = label;
  show_portal(app, path, dev_origin(app).as_ref());
}

/// Loads `url` in the webview that asked.
fn load_in(app: &AppHandle, url: Url, label: &str) {
  #[cfg(desktop)]
  if label != MAIN {
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
      if let Err(e) = pane::load(&app, url).await {
        log::warn!("canvas pane: {e}");
      }
    });
    return;
  }
  let _ = label;
  navigate_main(app, url);
}

/// On desktop, Canvas pages the portal's webview asks for open in the pane.
/// The portal path that does that, or `None`.
#[cfg(desktop)]
fn pane_page(url: &Url, label: &str) -> Option<String> {
  if label != MAIN || !links::is_canvas(url) {
    return None;
  }
  let mut to = url.path().to_string();
  if let Some(q) = url.query() {
    to = format!("{to}?{q}");
  }
  let query: String = url::form_urlencoded::Serializer::new(String::new()).append_pair("to", &to).finish();
  Some(format!("/app/canvas?{query}"))
}

/// Decides a navigation in the webview `label`: true lets it load.
pub(crate) fn allow_navigation(app: &AppHandle, url: &Url, label: &str) -> bool {
  let dev = dev_origin(app);
  let dev = dev.as_ref();
  if let Some(back) = take_after_sign_in(url) {
    send_to_portal(app, &back, label);
    // The pane carries on to Canvas behind the portal page.
    if label == MAIN {
      return false;
    }
  }
  if cfg!(debug_assertions) && !links::is_portal(url, dev) {
    log::info!("{label} nav {}", links::describe(url));
  }
  match links::navigation(url, dev, may_skip_picker(url)) {
    // The portal never loads inside the Canvas pane.
    Nav::Allow if label != MAIN && links::is_portal(url, dev) => {
      log::warn!("blocked the portal in the {label} webview");
      false
    }
    #[cfg(desktop)]
    Nav::Allow if let Some(path) = pane_page(url, label) => {
      route_portal(app, &path);
      false
    }
    Nav::Allow => {
      // `tauri dev` signs in on the dev server's own callback page.
      if is_oauth_return(url, dev) {
        set_microsoft(app, true);
      }
      true
    }
    Nav::OpenWithSystem(target) => {
      open_with_system(app, &target);
      false
    }
    Nav::Portal(path) => {
      send_to_portal(app, &path, label);
      false
    }
    Nav::Load(target) => {
      load_in(app, target, label);
      false
    }
    Nav::Block => {
      log::warn!("blocked navigation to {}", links::describe(url));
      false
    }
  }
}

/// New tabs: portal and Canvas pages load in the app window (My Classes opens
/// Canvas courses in a new tab; Canvas opens some of its own pages that way).
/// Outside pages (signed file links, invoices, class sessions, Canvas tools)
/// go to the browser.
pub(crate) fn open_new_window(app: &AppHandle, url: Url, label: &str) {
  let dev = dev_origin(app);
  let dev = dev.as_ref();
  match links::navigation(&url, dev, may_skip_picker(&url)) {
    Nav::Portal(path) => send_to_portal(app, &path, label),
    Nav::OpenWithSystem(target) => open_with_system(app, &target),
    Nav::Load(target) => load_in(app, target, label),
    #[cfg(desktop)]
    Nav::Allow if let Some(path) = pane_page(&url, label) => route_portal(app, &path),
    Nav::Allow if links::is_portal(&url, dev) => navigate_main(app, url),
    Nav::Allow if links::stays_in_app(&url, dev) => load_in(app, url, label),
    Nav::Allow if links::is_system_scheme(&url) => open_with_system(app, &url),
    Nav::Allow | Nav::Block => {}
  }
}

fn build_main_window(app: &AppHandle) -> tauri::Result<WebviewWindow> {
  let dev = dev_origin(app);

  let (nav_app, popup_app) = (app.clone(), app.clone());
  let (load_app, load_dev) = (app.clone(), dev);

  let builder = WebviewWindowBuilder::new(app, MAIN, WebviewUrl::App("index.html".into()))
    .initialization_script(include_str!("bridge.js"))
    .initialization_script(canvas_script(false))
    .on_navigation(move |url| allow_navigation(&nav_app, url, MAIN))
    .on_new_window(move |url, _features| {
      open_new_window(&popup_app, url, MAIN);
      NewWindowResponse::Deny
    })
    // Safety net for script navigations off the app's pages (`location.href = …`).
    .on_page_load(move |window, payload| {
      if payload.event() == PageLoadEvent::Started && links::left_app(payload.url(), load_dev.as_ref()) {
        open_with_system(&load_app, payload.url());
        let _ = window.eval("history.back()");
      }
    });

  // Tells the portal it can keep Canvas beside its sidebar (pane.rs).
  #[cfg(desktop)]
  let builder = builder
    .initialization_script("if (window.top === window && (location.protocol !== 'https:' || location.hostname === 'tauri.localhost')) window.__AHS_CANVAS_PANE__ = true")
    .title("American Heritage")
    .inner_size(1200.0, 800.0)
    .min_inner_size(360.0, 600.0)
    .on_download(on_download);

  builder.build()
}

/// Desktop downloads (exports, generated PDFs) save to ~/Downloads with a
/// unique name, then show in Finder/Explorer, like a browser would.
#[cfg(desktop)]
pub(crate) fn on_download(webview: tauri::Webview, event: tauri::webview::DownloadEvent<'_>) -> bool {
  use std::{collections::HashMap, path::PathBuf, sync::Mutex};
  use tauri::webview::DownloadEvent;

  static PENDING: Mutex<Option<HashMap<String, PathBuf>>> = Mutex::new(None);
  match event {
    DownloadEvent::Requested { url, destination } => {
      log::info!("downloading {url} to {}", destination.display());
      PENDING.lock().unwrap().get_or_insert_with(HashMap::new).insert(url.to_string(), destination.clone());
    }
    DownloadEvent::Finished { url, path, success } => {
      // macOS reports no path here, so use the one chosen at the start.
      let saved = PENDING.lock().unwrap().as_mut().and_then(|m| m.remove(url.as_str()));
      match (success, path.or(saved)) {
        (true, Some(file)) => {
          if let Err(e) = webview.app_handle().opener().reveal_item_in_dir(&file) {
            log::warn!("downloaded {} but could not reveal it: {e}", file.display());
          }
        }
        (true, None) => {}
        (false, _) => log::warn!("download failed: {url}"),
      }
    }
    _ => {}
  }
  true
}

/// Finishes a Microsoft sign-in that came back through the OS as a deep link
/// (`ahsapp://auth-callback`, e.g. from an older build that signed in in the
/// browser): load the portal's own callback page with the same query.
/// Runs off the calling thread for the same reason as `open_with_system`:
/// reading the window's URL waits on the UI thread.
fn finish_sign_in(app: &AppHandle, path: &str) {
  let (app, path) = (app.clone(), path.to_string());
  tauri::async_runtime::spawn_blocking(move || {
    let Some(window) = main_webview(&app) else { return };
    match window.url().ok().and_then(|current| current.join(&path).ok()) {
      Some(url) => {
        log::info!("finishing sign-in");
        set_microsoft(&app, true);
        let _ = window.navigate(url);
        #[cfg(desktop)]
        if let Some(window) = app.get_window(MAIN) {
          let _ = window.unminimize();
          let _ = window.set_focus();
        }
      }
      None => log::warn!("could not resolve sign-in return path"),
    }
  });
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
  let builder = tauri::Builder::default();

  // On Windows and Linux a deep link starts a second copy of the app; this
  // passes the link to the running one instead. Must be the first plugin.
  #[cfg(desktop)]
  let builder = builder.plugin(tauri_plugin_single_instance::init(|app, _argv, _cwd| {
    if let Some(w) = app.get_window(MAIN) {
      let _ = w.unminimize();
      let _ = w.set_focus();
    }
  }));

  builder
    .plugin(tauri_plugin_opener::init())
    .plugin(tauri_plugin_deep_link::init())
    .plugin(tauri_plugin_notification::init())
    .manage(canvas::CanvasState::new())
    .plugin(
      tauri_plugin_log::Builder::default()
        .level(if cfg!(debug_assertions) { log::LevelFilter::Info } else { log::LevelFilter::Warn })
        .build(),
    )
    .invoke_handler(tauri::generate_handler![
      open_external,
      notify,
      canvas_sign_in,
      canvas_sign_out,
      canvas::canvas_status,
      canvas::canvas_api,
      #[cfg(desktop)]
      pane::canvas_pane_show,
      #[cfg(desktop)]
      pane::canvas_pane_bounds,
      #[cfg(desktop)]
      pane::canvas_pane_warm,
      #[cfg(desktop)]
      pane::canvas_pane_go,
      #[cfg(desktop)]
      reader::canvas_page_grade,
    ])
    .setup(|app| {
      let handle = app.handle().clone();
      MICROSOFT.store(marker_path(&handle).is_some_and(|p| p.exists()), Ordering::SeqCst);
      build_main_window(&handle)?;

      #[cfg(any(windows, target_os = "linux"))]
      app.deep_link().register_all()?;

      // Link received while running.
      let on_link = handle.clone();
      app.deep_link().on_open_url(move |event| {
        for url in event.urls() {
          if let Some(path) = links::auth_return_path(&url) {
            finish_sign_in(&on_link, &path);
          }
        }
      });

      // App launched by the link (on phones the OS may have closed the app
      // while the browser was open).
      if let Some(path) = app
        .deep_link()
        .get_current()
        .ok()
        .flatten()
        .and_then(|urls| urls.iter().find_map(links::auth_return_path))
      {
        finish_sign_in(&handle, &path);
      }
      Ok(())
    })
    .run(tauri::generate_context!())
    .expect("error while running the AHS app");
}
