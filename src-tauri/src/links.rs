//! Where a URL should open: inside the app, in the system browser, or as part
//! of signing in. Kept free of Tauri types so it can be unit tested.
//!
//! The app window has no address bar or back button, so pages outside the
//! app belong in the system browser. Three hooks enforce that (see lib.rs):
//! `bridge.js` catches link clicks, `on_new_window` catches `window.open`, and
//! `on_page_load` catches any other main-frame navigation off the app.
//! `on_navigation` can't do it alone: on macOS and iOS it also runs for iframes
//! (the portal embeds PDFs and videos), so it only blocks non-web schemes and
//! rewrites the few navigations below.
//!
//! Microsoft sign-in happens in the app window, so the window keeps the
//! Microsoft session. That is what signs the student in to Canvas: the school's
//! Canvas is the one outside site that stays in the app, and its own Microsoft
//! login completes without typing. A few Canvas pages are replaced by the
//! portal's own versions (`canvas_hook`). Canvas pages are a remote origin, so
//! they can't call the app's commands; they ask for the two things they need
//! (open a link with the system, go back to the portal) by navigating to
//! `ahsapp://open?url=…` and `ahsapp://portal/<path>`.
//!
//! Never mint `/login/session_token` links with an admin token: Canvas signs
//! that session in as the token's OWNER, only masquerading as the student.
//! (Canvas's own SSO hands sessions over with `session_token` too, so those
//! links must load untouched; the app just never makes its own.)

use url::Url;

/// Where Supabase sends the browser after Microsoft sign-in. Already on
/// Supabase's redirect allowlist (the earlier Android and iOS apps used it).
pub const AUTH_CALLBACK: &str = "ahsapp://auth-callback";

/// The portal page that finishes a sign-in (`web/src/app/auth/callback`).
const PORTAL_CALLBACK_PATH: &str = "/auth/callback";

/// The school's Canvas. Only this host stays in the app; every other
/// Instructure host (file downloads, Studio, other schools) is an outside site.
pub const CANVAS_HOST: &str = "american-heritage.instructure.com";
pub const CANVAS_ORIGIN: &str = "https://american-heritage.instructure.com";

/// Portal pages that replace Canvas pages.
const PORTAL_INBOX: &str = "/app/student/inbox";
const PORTAL_GRADES: &str = "/app/student/grades";

/// The picker's "Sign in with School Email" option (SAML through the school's
/// Microsoft tenant), which skips Instructure's login picker. From the
/// picker's public settings (iad.login.instructure.com/settings/
/// discovery-page.<org>.json). `/login/microsoft` is a different provider
/// that Canvas rejects for student logins. If the id ever changes, the
/// once-a-minute limit in lib.rs means the picker shows instead of looping.
pub const CANVAS_SCHOOL_LOGIN: &str = "https://american-heritage.instructure.com/login/saml/2355";

/// Instructure's sign-in services for the school, cleared on sign-out.
pub const CANVAS_SIGN_IN_ORIGINS: &[&str] =
  &["https://036e2008-1d05-4247-b501-2feff1a38a77.iad.login.instructure.com", "https://sso.canvaslms.com"];

/// Schemes handed to the operating system. Anything else (file:, custom app
/// schemes) is never opened from web content.
const SYSTEM_SCHEMES: &[&str] = &["http", "https", "mailto", "tel", "sms"];

/// Microsoft's sign-in pages (including MFA and "stay signed in"). Shown in
/// the app window: the portal's sign-in and Canvas's both pass through them.
const MICROSOFT_SIGN_IN_HOSTS: &[&str] = &[
  "login.microsoftonline.com",
  "login.microsoft.com",
  "login.live.com",
  "account.live.com",
  "mysignins.microsoft.com",
  "autologon.microsoftazuread-sso.com",
];

/// Where cookies for the Microsoft session live, cleared on sign-out.
pub const MICROSOFT_COOKIE_ORIGINS: &[&str] =
  &["https://login.microsoftonline.com", "https://login.microsoft.com", "https://login.live.com"];

#[derive(Debug, PartialEq)]
pub enum Nav {
  /// Let the webview load it.
  Allow,
  /// Cancel, and open this URL with the system instead.
  OpenWithSystem(Url),
  /// Cancel and do nothing.
  Block,
  /// Cancel, and show this portal path (with query) in the app window.
  Portal(String),
  /// Cancel, and load this URL in the app window instead.
  Load(Url),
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

pub fn is_canvas(url: &Url) -> bool {
  url.scheme() == "https" && url.host_str() == Some(CANVAS_HOST) && url.port().is_none()
}

/// Pages that belong in the app window: the portal, the school's Canvas, and
/// the sign-in pages both pass through.
pub fn stays_in_app(url: &Url, dev_origin: Option<&Url>) -> bool {
  is_portal(url, dev_origin) || is_canvas(url) || is_sign_in_page(url)
}

fn host_is(host: &str, name: &str) -> bool {
  host == name || host.strip_suffix(name).is_some_and(|rest| rest.ends_with('.'))
}

/// Supabase's auth endpoints, Microsoft's sign-in pages, and Instructure's
/// Canvas login services: the login picker (`*.login.instructure.com`) and
/// the SSO service Microsoft returns to (`sso.canvaslms.com`) before Canvas.
pub fn is_sign_in_page(url: &Url) -> bool {
  if url.scheme() != "https" {
    return false;
  }
  let Some(host) = url.host_str() else { return false };
  (host.ends_with(".supabase.co") && url.path().starts_with("/auth/v1/"))
    || MICROSOFT_SIGN_IN_HOSTS.iter().any(|h| host_is(host, h))
    || host_is(host, "login.instructure.com")
    || host == "sso.canvaslms.com"
}

/// `scheme://host/path?key&key` for logs: no query values (codes, tokens).
pub fn describe(url: &Url) -> String {
  let keys: Vec<String> = url.query_pairs().map(|(k, _)| k.into_owned()).collect();
  let mut out = format!("{}://{}{}", url.scheme(), url.host_str().unwrap_or(""), url.path());
  if !keys.is_empty() {
    out.push('?');
    out.push_str(&keys.join("&"));
  }
  out
}

/// Instructure's login picker for the school ("Sign in with School Email" /
/// "Direct Canvas Login"), where Canvas sends anyone who isn't signed in.
pub fn is_canvas_login_picker(url: &Url) -> bool {
  url.scheme() == "https"
    && url.host_str().is_some_and(|h| host_is(h, "login.instructure.com"))
    && url.path().starts_with("/discovery")
}

/// Canvas's own steps of a sign-in. Not a sign that anyone is signed in yet.
pub fn is_canvas_sign_in(url: &Url) -> bool {
  let path = url.path().to_ascii_lowercase();
  is_canvas(url) && ["/login", "/saml2"].iter().any(|p| path == *p || path.starts_with(&format!("{p}/")))
}

/// Where the bundled portal is served: `tauri://localhost` on macOS and iOS,
/// `http://tauri.localhost` on Windows and Android, the dev server in `tauri dev`.
pub fn portal_origin(dev_origin: Option<&Url>) -> Url {
  if let Some(dev) = dev_origin {
    return dev.clone();
  }
  let origin = if cfg!(any(windows, target_os = "android")) {
    "http://tauri.localhost"
  } else {
    "tauri://localhost"
  };
  Url::parse(origin).expect("static origin")
}

/// `path` on the portal. `None` unless it is a plain absolute path, so a
/// page can't use it to reach another origin (`//evil.example`, `https:…`).
pub fn portal_url(path: &str, dev_origin: Option<&Url>) -> Option<Url> {
  if !path.starts_with('/') || path.starts_with("//") || path.contains('\\') {
    return None;
  }
  let origin = portal_origin(dev_origin);
  let url = origin.join(path).ok()?;
  // Compared by parts: `tauri://` origins are opaque and never equal.
  let same = url.scheme() == origin.scheme() && url.host_str() == origin.host_str() && url.port() == origin.port();
  same.then_some(url)
}

/// Canvas pages the app replaces with the portal's own, as a portal path:
/// - the Inbox (`/conversations`, one thread → `?id=`) → our Inbox
/// - grades (`/grades`, `/courses/<id>/grades[/<student>]`) → our Grades
pub fn canvas_hook(url: &Url) -> Option<String> {
  if !is_canvas(url) {
    return None;
  }
  let path = url.path().trim_end_matches('/');
  let segments: Vec<&str> = path.split('/').skip(1).collect();
  let is_id = |s: &str| !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit());

  match segments.as_slice() {
    ["conversations", rest @ ..] => {
      // `/conversations/123`, or the inbox app's `#/conversations/123` /
      // `#filter=…&conversation_id=123` style fragments.
      let id = rest
        .first()
        .copied()
        .filter(|s| is_id(s))
        .map(str::to_string)
        .or_else(|| url.fragment().and_then(conversation_id_in_fragment));
      Some(match id {
        Some(id) => format!("{PORTAL_INBOX}?id={id}"),
        None => PORTAL_INBOX.to_string(),
      })
    }
    ["grades"] => Some(PORTAL_GRADES.to_string()),
    ["courses", course, "grades"] | ["courses", course, "grades", _] if is_id(course) => {
      Some(format!("{PORTAL_GRADES}?course={course}"))
    }
    _ => None,
  }
}

fn conversation_id_in_fragment(fragment: &str) -> Option<String> {
  let digits = |s: &str| {
    let id: String = s.chars().take_while(char::is_ascii_digit).collect();
    (!id.is_empty()).then_some(id)
  };
  if let Some(i) = fragment.find("conversations/") {
    return digits(&fragment[i + "conversations/".len()..]);
  }
  fragment
    .split(['&', '?'])
    .find_map(|kv| kv.strip_prefix("conversation_id=").and_then(digits))
}

/// `ahsapp://portal/<path>` and `ahsapp://open?url=…`, the requests a Canvas
/// page makes by navigating, and `ahsapp://auth-callback?…`, where Supabase
/// sends the window at the end of Microsoft sign-in. (A page can navigate
/// there too, but the portal only accepts a code that matches the PKCE
/// verifier it stored when it started sign-in.)
fn app_request(url: &Url) -> Nav {
  if let Some(path) = auth_return_path(url) {
    return Nav::Portal(path);
  }
  match url.host_str() {
    Some("portal") => {
      let mut path = url.path().to_string();
      if path.is_empty() {
        path.push('/');
      }
      if let Some(q) = url.query() {
        path.push('?');
        path.push_str(q);
      }
      if path.starts_with("//") { Nav::Block } else { Nav::Portal(path) }
    }
    Some("open") => {
      let target = url.query_pairs().find(|(k, _)| k == "url").and_then(|(_, v)| Url::parse(&v).ok());
      match target {
        Some(t) if is_system_scheme(&t) => Nav::OpenWithSystem(t),
        _ => Nav::Block,
      }
    }
    _ => Nav::Block,
  }
}

/// Policy for every navigation, including iframes on Apple platforms.
/// `microsoft` = the app was signed in with Microsoft, so Canvas's login
/// picker can go straight to the school-email login (the caller limits how
/// often, so a failed Canvas sign-in can't loop through Microsoft).
pub fn navigation(url: &Url, dev_origin: Option<&Url>, microsoft: bool) -> Nav {
  match url.scheme() {
    "http" | "https" => {
      if let Some(start) = sign_in_handoff(url, dev_origin) {
        Nav::Load(start)
      } else if let Some(path) = canvas_hook(url) {
        Nav::Portal(path)
      } else if microsoft && is_canvas_login_picker(url) {
        Nav::Load(Url::parse(CANVAS_SCHOOL_LOGIN).expect("static url"))
      } else {
        Nav::Allow
      }
    }
    "ahsapp" => app_request(url),
    // App assets, srcdoc/blank iframes, generated files.
    "tauri" | "asset" | "about" | "blob" | "data" => Nav::Allow,
    _ if is_system_scheme(url) => Nav::OpenWithSystem(url.clone()),
    _ => Nav::Block,
  }
}

/// The portal starts Microsoft sign-in by sending the window to Supabase's
/// `/auth/v1/authorize` with `redirect_to=<origin>/auth/callback`. Inside the
/// app that origin is `tauri://localhost`, which Supabase won't redirect to,
/// so the same URL loads (in the window) with the return address swapped for
/// `AUTH_CALLBACK`, which Supabase allows; `navigation` turns that return into
/// the portal's own callback page.
///
/// Returns `None` for any other URL, for one already swapped, and during `tauri dev` (the portal's dev
/// origin, http://localhost:3000, is one Supabase already redirects to).
pub fn sign_in_handoff(url: &Url, dev_origin: Option<&Url>) -> Option<Url> {
  let host = url.host_str()?;
  if !host.ends_with(".supabase.co") || url.path() != "/auth/v1/authorize" {
    return None;
  }
  let redirect = url.query_pairs().find(|(k, _)| k == "redirect_to");
  // Already swapped: loading the handoff asks `navigation` about it again, and
  // swapping it a second time would loop without ever reaching Microsoft.
  if redirect.as_ref().is_some_and(|(_, v)| v == AUTH_CALLBACK) {
    return None;
  }
  if let Some(dev) = dev_origin {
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

/// A main-frame page load that left the app's pages (e.g. a script set
/// `location.href` to another site). The caller opens it in the browser and
/// steps the window back.
pub fn left_app(url: &Url, dev_origin: Option<&Url>) -> bool {
  matches!(url.scheme(), "http" | "https") && !stays_in_app(url, dev_origin)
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
  fn sign_in_stays_in_the_window_returning_to_the_deep_link() {
    let Nav::Load(handoff) = navigation(&u(AUTHORIZE), None, false) else {
      panic!("expected the sign-in to load in the window")
    };
    let q: Vec<(String, String)> = handoff.query_pairs().map(|(k, v)| (k.into(), v.into())).collect();
    assert!(q.contains(&("redirect_to".into(), AUTH_CALLBACK.into())));
    assert!(q.contains(&("code_challenge".into(), "abc".into())));
    assert!(q.contains(&("provider".into(), "azure".into())));
    assert_eq!(q.iter().filter(|(k, _)| k == "redirect_to").count(), 1);
    // Loading the handoff comes back through `navigation`, which must let it go.
    assert_eq!(navigation(&handoff, None, false), Nav::Allow);
    assert_eq!(navigation(&handoff, Some(&u("http://localhost:3000")), false), Nav::Allow);
  }

  #[test]
  fn sign_in_stays_in_the_webview_during_tauri_dev() {
    let dev = u("http://localhost:3000");
    let url = u("https://x.supabase.co/auth/v1/authorize?provider=azure&redirect_to=http%3A%2F%2Flocalhost%3A3000%2Fauth%2Fcallback");
    assert_eq!(navigation(&url, Some(&dev), false), Nav::Allow);
    // ...but a bundled-origin return address is still swapped.
    assert!(matches!(navigation(&u(AUTHORIZE), Some(&dev), false), Nav::Load(_)));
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
      assert_eq!(navigation(&u(s), None, false), Nav::Allow, "{s}");
    }
  }

  #[test]
  fn mail_and_phone_go_to_the_system_other_schemes_are_blocked() {
    assert!(matches!(navigation(&u("mailto:office@example.org?subject=Hi"), None, false), Nav::OpenWithSystem(_)));
    assert!(matches!(navigation(&u("tel:+18015551234"), None, false), Nav::OpenWithSystem(_)));
    assert_eq!(navigation(&u("file:///etc/passwd"), None, false), Nav::Block);
    assert_eq!(navigation(&u("javascript:alert(1)"), None, false), Nav::Block);
    assert_eq!(navigation(&u("ms-settings:privacy"), None, false), Nav::Block);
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
  fn leaving_the_app() {
    let dev = u("http://localhost:3000");
    assert!(left_app(&u("https://americanheritageschool.org/news"), None));
    assert!(!left_app(&u("tauri://localhost/app"), None));
    assert!(!left_app(&u("http://tauri.localhost/app"), None));
    // Sign-in pages stay in the window, in dev and bundled builds.
    for s in [
      "https://login.microsoftonline.com/tenant/oauth2/v2.0/authorize",
      "https://login.microsoft.com/common/oauth2/v2.0/authorize",
      "https://x.supabase.co/auth/v1/callback?code=1",
      "https://iad.login.instructure.com/discovery/036e2008",
      "https://sso.canvaslms.com/login/oauth2/callback?code=x&state=y",
    ] {
      assert!(!left_app(&u(s), Some(&dev)), "{s}");
      assert!(!left_app(&u(s), None), "{s}");
    }
    // ...but not Supabase file links, or look-alike hosts.
    assert!(left_app(&u("https://x.supabase.co/storage/v1/object/sign/files/a.pdf?token=t"), None));
    assert!(left_app(&u("https://evil-supabase.co.example.com/auth/v1/x"), Some(&dev)));
    assert!(left_app(&u("https://evillogin.microsoftonline.com/"), None));
    assert!(left_app(&u("https://login.microsoftonline.com.evil.example/"), None));
    assert!(left_app(&u("http://login.microsoftonline.com/"), None));
    assert!(left_app(&u("https://evil.canvaslms.com/"), None));
  }

  #[test]
  fn canvas_stays_in_the_app_other_instructure_hosts_do_not() {
    assert!(!left_app(&u("https://american-heritage.instructure.com/courses/1"), None));
    assert!(left_app(&u("http://american-heritage.instructure.com/courses/1"), None));
    assert!(left_app(&u("https://american-heritage.instructure.com:8443/"), None));
    assert!(left_app(&u("https://ahsonline.instructure.com/"), None));
    assert!(left_app(&u("https://american-heritage.instructure.com.evil.example/"), None));
    assert!(left_app(&u("https://inst-fs-iad-prod.inscloudgate.net/files/x"), None));
  }

  #[test]
  fn canvas_pages_the_portal_replaces() {
    let hook = |s: &str| canvas_hook(&u(s));
    assert_eq!(hook("https://american-heritage.instructure.com/conversations").as_deref(), Some("/app/student/inbox"));
    assert_eq!(
      hook("https://american-heritage.instructure.com/conversations#filter=type=inbox").as_deref(),
      Some("/app/student/inbox")
    );
    assert_eq!(hook("https://american-heritage.instructure.com/conversations/77").as_deref(), Some("/app/student/inbox?id=77"));
    assert_eq!(
      hook("https://american-heritage.instructure.com/conversations#/conversations/123?label=x").as_deref(),
      Some("/app/student/inbox?id=123")
    );
    assert_eq!(
      hook("https://american-heritage.instructure.com/conversations?a=1#filter=type=inbox&conversation_id=9").as_deref(),
      Some("/app/student/inbox?id=9")
    );
    assert_eq!(hook("https://american-heritage.instructure.com/grades").as_deref(), Some("/app/student/grades"));
    assert_eq!(hook("https://american-heritage.instructure.com/grades/").as_deref(), Some("/app/student/grades"));
    assert_eq!(
      hook("https://american-heritage.instructure.com/courses/3644500/grades").as_deref(),
      Some("/app/student/grades?course=3644500")
    );
    assert_eq!(
      hook("https://american-heritage.instructure.com/courses/3644500/grades/991").as_deref(),
      Some("/app/student/grades?course=3644500")
    );
    // Not hooked (sign-in included: Canvas's own Microsoft login must run).
    for s in [
      "https://american-heritage.instructure.com/login",
      "https://american-heritage.instructure.com/login/microsoft",
      "https://american-heritage.instructure.com/login/session_token?session_token=abc",
      "https://american-heritage.instructure.com/login/oauth2/auth?client_id=1",
      "https://american-heritage.instructure.com/courses/1/assignments/2",
      "https://american-heritage.instructure.com/courses/abc/grades",
      "https://american-heritage.instructure.com/courses/1/gradebook",
      "https://american-heritage.instructure.com/",
      "https://ahsonline.instructure.com/conversations",
      "https://american-heritage.instructure.com/api/v1/conversations",
    ] {
      assert_eq!(hook(s), None, "{s}");
    }
  }

  #[test]
  fn hooked_canvas_pages_navigate_to_the_portal() {
    assert_eq!(
      navigation(&u("https://american-heritage.instructure.com/grades"), None, false),
      Nav::Portal("/app/student/grades".into())
    );
    assert_eq!(navigation(&u("https://american-heritage.instructure.com/courses/5"), None, false), Nav::Allow);
  }

  #[test]
  fn requests_from_canvas_pages() {
    assert_eq!(navigation(&u("ahsapp://portal/app"), None, false), Nav::Portal("/app".into()));
    assert_eq!(
      navigation(&u("ahsapp://portal/app/student/inbox?id=4"), None, false),
      Nav::Portal("/app/student/inbox?id=4".into())
    );
    assert_eq!(navigation(&u("ahsapp://portal"), None, false), Nav::Portal("/".into()));
    assert_eq!(navigation(&u("ahsapp://portal//evil.example/x"), None, false), Nav::Block);
    assert_eq!(
      navigation(&u("ahsapp://open?url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D1"), None, false),
      Nav::OpenWithSystem(u("https://www.youtube.com/watch?v=1"))
    );
    assert_eq!(navigation(&u("ahsapp://open?url=file%3A%2F%2F%2Fetc%2Fpasswd"), None, false), Nav::Block);
    assert_eq!(navigation(&u("ahsapp://open"), None, false), Nav::Block);
    // Supabase's return at the end of in-window Microsoft sign-in.
    assert_eq!(navigation(&u("ahsapp://auth-callback?code=1"), None, false), Nav::Portal("/auth/callback?code=1".into()));
    assert_eq!(navigation(&u("ahsapp://other?code=1"), None, false), Nav::Block);
  }

  #[test]
  fn canvas_login_picker_goes_to_school_email_after_a_microsoft_sign_in() {
    let picker = u("https://iad.login.instructure.com/discovery/036e2008-1d05-4247-b501-2feff1a38a77");
    assert_eq!(navigation(&picker, None, true), Nav::Load(u(CANVAS_SCHOOL_LOGIN)));
    // Families sign in with an email code; they keep the picker (Canvas logins).
    assert_eq!(navigation(&picker, None, false), Nav::Allow);
    assert_eq!(navigation(&u("https://iad.login.instructure.com/other"), None, true), Nav::Allow);
    assert_eq!(navigation(&u("https://evil.example/discovery/x"), None, true), Nav::Allow);
  }

  #[test]
  fn canvas_sign_in_steps() {
    for step in ["/login", "/login/saml/2355", "/login/oauth2/callback?code=x", "/SAML2/Login?SAMLRequest=x"] {
      assert!(is_canvas_sign_in(&u(&format!("{CANVAS_ORIGIN}{step}"))), "{step}");
    }
    for page in ["/", "/courses/5", "/loginfo"] {
      assert!(!is_canvas_sign_in(&u(&format!("{CANVAS_ORIGIN}{page}"))), "{page}");
    }
    assert!(!is_canvas_sign_in(&u("https://sso.canvaslms.com/login/oauth2/callback")));
  }

  #[test]
  fn canvas_sso_hand_offs_load_untouched() {
    // Canvas's SSO service returns to Canvas with a session token; stripping it loops sign-in.
    assert_eq!(navigation(&u("https://american-heritage.instructure.com/?session_token=abc"), None, true), Nav::Allow);
  }

  #[test]
  fn portal_urls_stay_on_the_portal() {
    let dev = u("http://localhost:3000");
    assert_eq!(portal_url("/app/student/inbox?id=4", Some(&dev)), Some(u("http://localhost:3000/app/student/inbox?id=4")));
    assert_eq!(portal_url("//evil.example/x", Some(&dev)), None);
    assert_eq!(portal_url("https://evil.example/", Some(&dev)), None);
    assert_eq!(portal_url("app", Some(&dev)), None);
    assert_eq!(portal_url("/\\evil.example", Some(&dev)), None);
    let bundled = portal_url("/app", None).unwrap();
    assert!(is_portal(&bundled, None), "{bundled}");
  }
}
