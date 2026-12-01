//! The native shell around the portal. The portal itself (web/) is built
//! unchanged; everything app-specific lives here: the window, link handling,
//! the Microsoft sign-in hand-off and downloads.

mod links;

use links::Nav;
use tauri::webview::{NewWindowResponse, PageLoadEvent};
use tauri::{AppHandle, Manager, Url, WebviewUrl, WebviewWindow, WebviewWindowBuilder};
use tauri_plugin_deep_link::DeepLinkExt;
use tauri_plugin_opener::OpenerExt;

const MAIN: &str = "main";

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
fn open_with_system(app: &AppHandle, url: &Url) {
  let (app, url) = (app.clone(), url.clone());
  tauri::async_runtime::spawn_blocking(move || {
    if let Err(e) = app.opener().open_url(url.as_str(), None::<&str>) {
      log::warn!("could not open {url}: {e}");
    }
  });
}

/// The Next.js dev server's origin during `tauri dev`; `None` in bundled builds.
fn dev_origin(app: &AppHandle) -> Option<Url> {
  if tauri::is_dev() {
    app.config().build.dev_url.clone()
  } else {
    None
  }
}

fn build_main_window(app: &AppHandle) -> tauri::Result<WebviewWindow> {
  let dev = dev_origin(app);

  let (nav_app, nav_dev) = (app.clone(), dev.clone());
  let (popup_app, popup_dev) = (app.clone(), dev.clone());
  let (load_app, load_dev) = (app.clone(), dev);

  let builder = WebviewWindowBuilder::new(app, MAIN, WebviewUrl::App("index.html".into()))
    .initialization_script(include_str!("bridge.js"))
    .on_navigation(move |url| match links::navigation(url, nav_dev.as_ref()) {
      Nav::Allow => true,
      Nav::OpenWithSystem(target) => {
        open_with_system(&nav_app, &target);
        false
      }
      Nav::Block => {
        log::warn!("blocked navigation to {url}");
        false
      }
    })
    // The portal only uses new tabs for outside pages (signed file links,
    // invoices, class sessions), so those go to the browser. A portal page
    // opened in a new tab loads in the app window instead.
    .on_new_window(move |url, _features| {
      if links::is_portal(&url, popup_dev.as_ref()) {
        let app = popup_app.clone();
        tauri::async_runtime::spawn(async move {
          if let Some(w) = app.get_webview_window(MAIN) {
            let _ = w.navigate(url);
          }
        });
      } else if links::is_system_scheme(&url) {
        open_with_system(&popup_app, &url);
      }
      NewWindowResponse::Deny
    })
    // Safety net for script navigations off the portal (`location.href = …`).
    .on_page_load(move |window, payload| {
      if payload.event() == PageLoadEvent::Started && links::left_portal(payload.url(), load_dev.as_ref()) {
        open_with_system(&load_app, payload.url());
        let _ = window.eval("history.back()");
      }
    });

  #[cfg(desktop)]
  let builder = builder
    .title("American Heritage")
    .inner_size(1200.0, 800.0)
    .min_inner_size(360.0, 600.0)
    .on_download(on_download);

  builder.build()
}

/// Desktop downloads (exports, generated PDFs) save to ~/Downloads with a
/// unique name, then show in Finder/Explorer, like a browser would.
#[cfg(desktop)]
fn on_download(webview: tauri::Webview, event: tauri::webview::DownloadEvent<'_>) -> bool {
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

/// Finishes Microsoft sign-in: the browser came back on `ahsapp://auth-callback`,
/// so load the portal's own callback page with the same query, in the app.
/// Runs off the calling thread for the same reason as `open_with_system`:
/// reading the window's URL waits on the UI thread.
fn finish_sign_in(app: &AppHandle, path: &str) {
  let (app, path) = (app.clone(), path.to_string());
  tauri::async_runtime::spawn_blocking(move || {
    let Some(window) = app.get_webview_window(MAIN) else { return };
    match window.url().ok().and_then(|current| current.join(&path).ok()) {
      Some(url) => {
        log::info!("finishing sign-in");
        let _ = window.navigate(url);
        #[cfg(desktop)]
        {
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
  let mut builder = tauri::Builder::default();

  // On Windows and Linux a deep link starts a second copy of the app; this
  // passes the link to the running one instead. Must be the first plugin.
  #[cfg(desktop)]
  {
    builder = builder.plugin(tauri_plugin_single_instance::init(|app, _argv, _cwd| {
      if let Some(w) = app.get_webview_window(MAIN) {
        let _ = w.unminimize();
        let _ = w.set_focus();
      }
    }));
  }

  builder
    .plugin(tauri_plugin_opener::init())
    .plugin(tauri_plugin_deep_link::init())
    .plugin(
      tauri_plugin_log::Builder::default()
        .level(if cfg!(debug_assertions) { log::LevelFilter::Info } else { log::LevelFilter::Warn })
        .build(),
    )
    .invoke_handler(tauri::generate_handler![open_external])
    .setup(|app| {
      let handle = app.handle().clone();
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
