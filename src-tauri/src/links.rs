//! Where a URL should open: inside the app, in the system browser, or as the
//! Microsoft sign-in hand-off. Kept free of Tauri types so it can be unit tested.
//!
//! The app window has no address bar or back button, so pages outside the
//! portal belong in the system browser. Three hooks enforce that (see lib.rs):
//! `bridge.js` catches link clicks, `on_new_window` catches `window.open`, and
//! `on_page_load` catches any other main-frame navigation off the portal.
//! `on_navigation` can't do it alone: on macOS and iOS it also runs for iframes
//! (the portal embeds PDFs and videos), so it only blocks non-web schemes and
//! starts the sign-in hand-off.

use url::Url;

/// Where Supabase sends the browser after Microsoft sign-in. Already on
/// Supabase's redirect allowlist (the earlier Android and iOS apps used it).
pub const AUTH_CALLBACK: &str = "ahsapp://auth-callback";

/// The portal page that finishes a sign-in (`web/src/app/auth/callback`).
const PORTAL_CALLBACK_PATH: &str = "/auth/callback";

/// Schemes handed to the operating system. Anything else (file:, custom app
/// schemes) is never opened from web content.
const SYSTEM_SCHEMES: &[&str] = &["http", "https", "mailto", "tel", "sms"];

/// Hosts the Microsoft sign-in passes through. Only allowed in the main frame
/// during `tauri dev`, where sign-in runs inside the webview.
const SIGN_IN_HOST_SUFFIXES: &[&str] = &[
  ".supabase.co",
  "login.microsoftonline.com",
  "login.microsoft.com",
  "login.live.com",
  ".msauth.net",
  ".msftauth.net",
];

#[derive(Debug, PartialEq)]
pub enum Nav {
  /// Let the webview load it.
  Allow,
  /// Cancel, and open this URL with the system instead.
  OpenWithSystem(Url),
  /// Cancel and do nothing.
  Block,
}

/// True for pages served from the bundled portal: `tauri://localhost` on
/// macOS/iOS, `http(s)://tauri.localhost` on Windows/Android, and the Next.js
/// dev server during `tauri dev`.
pub fn is_portal(url: &Url, dev_origin: Option<&Url>) -> bool {
  match url.scheme() {
    "tauri" => url.host_str() == Some("localhost"),
    "http" | "https" => {
      url.host_str() == Some("tauri.localhost") || dev_origin.is_some_and(|d| d.origin() == url.origin())
    }
    _ => false,
  }
}

pub fn is_system_scheme(url: &Url) -> bool {
  SYSTEM_SCHEMES.contains(&url.scheme())
}

/// Policy for every navigation, including iframes on Apple platforms.
pub fn navigation(url: &Url, dev_origin: Option<&Url>) -> Nav {
  match url.scheme() {
    "http" | "https" => match sign_in_handoff(url, dev_origin) {
      Some(handoff) => Nav::OpenWithSystem(handoff),
      None => Nav::Allow,
    },
    // App assets, srcdoc/blank iframes, generated files.
    "tauri" | "asset" | "about" | "blob" | "data" => Nav::Allow,
    _ if is_system_scheme(url) => Nav::OpenWithSystem(url.clone()),
    _ => Nav::Block,
  }
}

/// The portal starts Microsoft sign-in by sending the window to Supabase's
/// `/auth/v1/authorize` with `redirect_to=<origin>/auth/callback`. Inside the
/// app that origin is `tauri://localhost`, which Supabase won't redirect to,
/// and Microsoft sign-in belongs in the real browser anyway. So the same URL
/// opens in the browser with the return address swapped for the app's deep
/// link; Supabase then hands the code back through `AUTH_CALLBACK`.
///
/// Returns `None` for any other URL, and during `tauri dev` (the portal's dev
/// origin, http://localhost:3000, is one Supabase already redirects to).
pub fn sign_in_handoff(url: &Url, dev_origin: Option<&Url>) -> Option<Url> {
  let host = url.host_str()?;
  if !host.ends_with(".supabase.co") || url.path() != "/auth/v1/authorize" {
    return None;
  }
  if let Some(dev) = dev_origin {
    let redirect = url.query_pairs().find(|(k, _)| k == "redirect_to");
    if redirect.and_then(|(_, v)| Url::parse(&v).ok()).is_some_and(|r| r.origin() == dev.origin()) {
      return None;
    }
  }
  let pairs: Vec<(String, String)> = url
    .query_pairs()
    .filter(|(k, _)| k != "redirect_to")
    .map(|(k, v)| (k.into_owned(), v.into_owned()))
    .collect();
  let mut handoff = url.clone();
  handoff
    .query_pairs_mut()
    .clear()
    .extend_pairs(pairs)
    .append_pair("redirect_to", AUTH_CALLBACK);
  Some(handoff)
}

/// `ahsapp://auth-callback?code=…` -> `/auth/callback?code=…` on the portal,
/// keeping the query (code or error) and any fragment (implicit-flow tokens).
pub fn auth_return_path(url: &Url) -> Option<String> {
  if url.scheme() != "ahsapp" || url.host_str() != Some("auth-callback") {
    return None;
  }
  let mut path = PORTAL_CALLBACK_PATH.to_string();
  if let Some(q) = url.query() {
    path.push('?');
    path.push_str(q);
  }
  if let Some(f) = url.fragment() {
    path.push('#');
    path.push_str(f);
  }
  Some(path)
}

/// A main-frame page load that left the portal (e.g. a script set
/// `location.href` to another site). The caller opens it in the browser and
/// steps the window back.
pub fn left_portal(url: &Url, dev_origin: Option<&Url>) -> bool {
  if !matches!(url.scheme(), "http" | "https") || is_portal(url, dev_origin) {
    return false;
  }
  // `tauri dev` signs in inside the webview, through Supabase and Microsoft.
  let signing_in = dev_origin.is_some()
    && url
      .host_str()
      .is_some_and(|h| SIGN_IN_HOST_SUFFIXES.iter().any(|s| h == s.trim_start_matches('.') || h.ends_with(s)));
  !signing_in
}

#[cfg(test)]
mod tests {
  use super::*;

  fn u(s: &str) -> Url {
    Url::parse(s).unwrap()
  }

  const AUTHORIZE: &str = "https://ugdarahfbmiqpcvrsbsg.supabase.co/auth/v1/authorize?provider=azure&redirect_to=tauri%3A%2F%2Flocalhost%2Fauth%2Fcallback&scopes=email+profile+openid&code_challenge=abc&code_challenge_method=s256";

  #[test]
  fn portal_origins() {
    let dev = u("http://localhost:3000");
    assert!(is_portal(&u("tauri://localhost/app"), None));
    assert!(is_portal(&u("http://tauri.localhost/app"), None));
    assert!(is_portal(&u("https://tauri.localhost/app"), None));
    assert!(is_portal(&u("http://localhost:3000/app"), Some(&dev)));
    assert!(!is_portal(&u("http://localhost:3000/app"), None));
    assert!(!is_portal(&u("https://app.americanheritageschool.org/app"), Some(&dev)));
  }

  #[test]
  fn sign_in_is_handed_to_the_browser_with_the_deep_link() {
    let Nav::OpenWithSystem(handoff) = navigation(&u(AUTHORIZE), None) else {
      panic!("expected hand-off")
    };
    let q: Vec<(String, String)> = handoff.query_pairs().map(|(k, v)| (k.into(), v.into())).collect();
    assert!(q.contains(&("redirect_to".into(), AUTH_CALLBACK.into())));
    assert!(q.contains(&("code_challenge".into(), "abc".into())));
    assert!(q.contains(&("provider".into(), "azure".into())));
    assert_eq!(q.iter().filter(|(k, _)| k == "redirect_to").count(), 1);
  }

  #[test]
  fn sign_in_stays_in_the_webview_during_tauri_dev() {
    let dev = u("http://localhost:3000");
    let url = u("https://x.supabase.co/auth/v1/authorize?provider=azure&redirect_to=http%3A%2F%2Flocalhost%3A3000%2Fauth%2Fcallback");
    assert_eq!(navigation(&url, Some(&dev)), Nav::Allow);
    // ...but a bundled-origin return address is still handed off.
    assert!(matches!(navigation(&u(AUTHORIZE), Some(&dev)), Nav::OpenWithSystem(_)));
  }

  #[test]
  fn iframes_and_web_loads_are_allowed() {
    for s in [
      "https://ugdarahfbmiqpcvrsbsg.supabase.co/storage/v1/object/sign/files/a.pdf?token=t",
      "https://www.youtube.com/embed/xyz",
      "about:srcdoc",
      "about:blank",
      "blob:tauri://localhost/1234",
      "tauri://localhost/app/pipeline",
    ] {
      assert_eq!(navigation(&u(s), None), Nav::Allow, "{s}");
    }
  }

  #[test]
  fn mail_and_phone_go_to_the_system_other_schemes_are_blocked() {
    assert!(matches!(navigation(&u("mailto:office@example.org?subject=Hi"), None), Nav::OpenWithSystem(_)));
    assert!(matches!(navigation(&u("tel:+18015551234"), None), Nav::OpenWithSystem(_)));
    assert_eq!(navigation(&u("file:///etc/passwd"), None), Nav::Block);
    assert_eq!(navigation(&u("javascript:alert(1)"), None), Nav::Block);
    assert_eq!(navigation(&u("ms-settings:privacy"), None), Nav::Block);
  }

  #[test]
  fn auth_return_maps_to_the_portal_callback() {
    assert_eq!(auth_return_path(&u("ahsapp://auth-callback?code=XYZ")).as_deref(), Some("/auth/callback?code=XYZ"));
    assert_eq!(
      auth_return_path(&u("ahsapp://auth-callback?error=access_denied&error_description=no")).as_deref(),
      Some("/auth/callback?error=access_denied&error_description=no")
    );
    assert_eq!(auth_return_path(&u("ahsapp://auth-callback#access_token=a")).as_deref(), Some("/auth/callback#access_token=a"));
    assert_eq!(auth_return_path(&u("ahsapp://other?code=1")), None);
    assert_eq!(auth_return_path(&u("https://auth-callback/?code=1")), None);
  }

  #[test]
  fn leaving_the_portal() {
    let dev = u("http://localhost:3000");
    assert!(left_portal(&u("https://americanheritageschool.org/news"), None));
    assert!(!left_portal(&u("tauri://localhost/app"), None));
    assert!(!left_portal(&u("http://tauri.localhost/app"), None));
    // Dev sign-in pages stay; the same pages in a bundled build don't.
    assert!(!left_portal(&u("https://login.microsoftonline.com/tenant/oauth2/v2.0/authorize"), Some(&dev)));
    assert!(!left_portal(&u("https://x.supabase.co/auth/v1/callback?code=1"), Some(&dev)));
    assert!(left_portal(&u("https://login.microsoftonline.com/tenant/oauth2/v2.0/authorize"), None));
    assert!(left_portal(&u("https://evil-supabase.co.example.com/"), Some(&dev)));
  }
}
