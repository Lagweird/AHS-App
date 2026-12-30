//! Canvas REST calls for the portal's Inbox and Grades pages, made with the
//! student's own Canvas session: the cookies of the Canvas pages in the app
//! window, which Canvas's Microsoft login set. Never the school's admin token
//! (a decision made for privacy), so these pages work only in the app.
//!
//! Each call reads the window's current Canvas cookies, so it follows
//! whatever Canvas session the window has: signed out there, signed out here
//! (`canvas_signed_out`; the portal then calls `canvas_sign_in`). Only this
//! school's Canvas host and `/api/v1/` paths are reachable, and only the
//! bundled portal can call these commands: Canvas pages are a remote origin,
//! which Tauri refuses for app commands.

use reqwest::header::{ACCEPT, COOKIE, HeaderValue, LINK};
use reqwest::{Method, StatusCode};
use serde::Serialize;
use serde_json::Value;
use tauri::{AppHandle, State, Url};

use crate::links::{CANVAS_ORIGIN, is_canvas};

const API_PREFIX: &str = "/api/v1/";
const USER_AGENT: &str = concat!("AHSApp/", env!("CARGO_PKG_VERSION"));

/// The HTTP client for Canvas calls (no cookie store of its own).
pub struct CanvasState(reqwest::Client);

impl CanvasState {
  pub fn new() -> Self {
    let client = reqwest::Client::builder()
      .user_agent(USER_AGENT)
      .redirect(reqwest::redirect::Policy::none())
      .timeout(std::time::Duration::from_secs(30))
      .build()
      .expect("http client");
    CanvasState(client)
  }
}

/// Errors as the portal sees them: `{ code, message, status? }`.
#[derive(Debug, Serialize, PartialEq)]
#[serde(tag = "code", rename_all = "snake_case")]
pub enum CanvasError {
  /// A method or path the proxy won't send.
  BadRequest { message: String },
  /// The window isn't signed in to Canvas (or Canvas ended the session):
  /// call `canvas_sign_in`.
  CanvasSignedOut { message: String },
  /// Canvas answered with another error status.
  #[serde(rename = "canvas_error")]
  Http { status: u16, message: String },
  /// Couldn't reach Canvas.
  Network { message: String },
}

impl From<reqwest::Error> for CanvasError {
  fn from(e: reqwest::Error) -> Self {
    CanvasError::Network { message: e.without_url().to_string() }
  }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Status {
  connected: bool,
  #[serde(skip_serializing_if = "Option::is_none")]
  user_id: Option<u64>,
}

#[derive(Serialize)]
pub struct ApiResponse {
  status: u16,
  data: Value,
  next: Option<String>,
}

fn canvas_origin() -> Url {
  Url::parse(CANVAS_ORIGIN).expect("static origin")
}

/// `path` (with an optional query, as `next` links carry) resolved on
/// Canvas, provided it stays on this host under `/api/v1/`. Dot segments are
/// resolved first, so `/api/v1/../login` is refused.
pub fn api_url(path: &str, query: &[(String, String)]) -> Result<Url, CanvasError> {
  let bad = |why: &str| CanvasError::BadRequest { message: format!("{why}: {path}") };
  if !path.starts_with(API_PREFIX) || path.contains('\\') || path.contains('#') {
    return Err(bad("only /api/v1/ paths"));
  }
  let mut url = canvas_origin().join(path).map_err(|_| bad("invalid path"))?;
  if !is_canvas(&url) || !url.path().starts_with(API_PREFIX) {
    return Err(bad("only /api/v1/ paths"));
  }
  if !query.is_empty() {
    url.query_pairs_mut().extend_pairs(query);
  }
  Ok(url)
}

/// The `rel="next"` page of a Canvas list as a path and query on Canvas, the
/// form `canvas_api` takes back.
pub fn next_page(link: Option<&str>) -> Option<String> {
  let link = link?;
  link.split(',').find_map(|part| {
    let (target, params) = part.split_once(';')?;
    if !params.split(';').any(|p| p.trim() == r#"rel="next""#) {
      return None;
    }
    let target = target.trim().strip_prefix('<')?.strip_suffix('>')?;
    let url = Url::parse(target).ok()?;
    if !is_canvas(&url) {
      return None;
    }
    let mut out = url.path().to_string();
    if let Some(q) = url.query() {
      out.push('?');
      out.push_str(q);
    }
    Some(out)
  })
}

/// Canvas prefixes JSON for session-authenticated requests with `while(1);`
/// so a hostile page can't read it as a script.
pub fn parse_body(text: &str) -> Value {
  let text = text.trim_start();
  let text = text.strip_prefix("while(1);").unwrap_or(text);
  if text.trim().is_empty() {
    return Value::Null;
  }
  serde_json::from_str(text).unwrap_or_else(|_| Value::String(text.chars().take(2000).collect()))
}

/// Canvas's error text: `{"errors":[{"message":…}]}`, `{"message":…}`, or the body.
fn error_message(data: &Value, status: StatusCode) -> String {
  data
    .pointer("/errors/0/message")
    .or_else(|| data.get("message"))
    .or_else(|| data.get("errors").filter(|e| e.is_string()))
    .and_then(Value::as_str)
    .map(str::to_string)
    .unwrap_or_else(|| status.canonical_reason().unwrap_or("Canvas error").to_string())
}

/// The window's Canvas cookies as `(name, value)` pairs. Off the async
/// runtime: reading cookies waits on the UI thread (and deadlocks WebView2 if
/// called from it).
async fn window_cookies(app: &AppHandle) -> Result<Vec<(String, String)>, CanvasError> {
  let Some(window) = crate::main_webview(app) else { return Ok(vec![]) };
  tauri::async_runtime::spawn_blocking(move || window.cookies_for_url(canvas_origin()))
    .await
    .map_err(|e| CanvasError::Network { message: e.to_string() })?
    .map(|cookies| cookies.iter().map(|c| (c.name().to_string(), c.value().to_string())).collect())
    .map_err(|e| CanvasError::Network { message: e.to_string() })
}

/// Canvas checks the `_csrf_token` cookie (URL-decoded) against this header on
/// every request that changes something.
fn csrf_token(cookies: &[(String, String)]) -> Option<String> {
  cookies
    .iter()
    .find(|(k, _)| k == "_csrf_token")
    .map(|(_, v)| percent_encoding::percent_decode_str(v).decode_utf8_lossy().into_owned())
}

fn cookie_header(cookies: &[(String, String)]) -> String {
  cookies.iter().map(|(k, v)| format!("{k}={v}")).collect::<Vec<_>>().join("; ")
}

async fn send(
  client: &reqwest::Client,
  cookies: &[(String, String)],
  method: Method,
  url: Url,
  body: Option<Value>,
) -> Result<ApiResponse, CanvasError> {
  let mut req = client
    .request(method.clone(), url)
    .header(ACCEPT, HeaderValue::from_static("application/json"))
    .header("X-Requested-With", "XMLHttpRequest")
    .header(COOKIE, cookie_header(cookies));
  if method != Method::GET
    && let Some(token) = csrf_token(cookies)
  {
    req = req.header("X-CSRF-Token", token);
  }
  if let Some(body) = body {
    req = req.json(&body);
  }
  let res = req.send().await?;
  let status = res.status();
  let next = next_page(res.headers().get(LINK).and_then(|v| v.to_str().ok()));
  let data = parse_body(&res.text().await?);

  // Canvas answers a signed-out API call with 401; a redirect means it wants
  // a page sign-in.
  if status == StatusCode::UNAUTHORIZED || status.is_redirection() {
    return Err(CanvasError::CanvasSignedOut { message: error_message(&data, status) });
  }
  if !status.is_success() {
    return Err(CanvasError::Http { status: status.as_u16(), message: error_message(&data, status) });
  }
  Ok(ApiResponse { status: status.as_u16(), data, next })
}

/// Whether the window has a working Canvas session.
#[tauri::command]
pub async fn canvas_status(app: AppHandle, state: State<'_, CanvasState>) -> Result<Status, CanvasError> {
  // No cookies: certainly signed out. Otherwise Canvas decides (401).
  let cookies = window_cookies(&app).await?;
  if cookies.is_empty() {
    return Ok(Status { connected: false, user_id: None });
  }
  match send(&state.0, &cookies, Method::GET, api_url("/api/v1/users/self", &[])?, None).await {
    Ok(r) => Ok(Status { connected: true, user_id: r.data.get("id").and_then(Value::as_u64) }),
    Err(CanvasError::CanvasSignedOut { .. }) => Ok(Status { connected: false, user_id: None }),
    Err(e) => Err(e),
  }
}

/// One Canvas REST call with the student's session. `query` is a list of
/// `[key, value]` pairs so keys like `include[]` can repeat.
#[tauri::command]
pub async fn canvas_api(
  app: AppHandle,
  state: State<'_, CanvasState>,
  method: String,
  path: String,
  query: Option<Vec<(String, String)>>,
  body: Option<Value>,
) -> Result<ApiResponse, CanvasError> {
  let method = match method.to_ascii_uppercase().as_str() {
    "GET" => Method::GET,
    "POST" => Method::POST,
    "PUT" => Method::PUT,
    "DELETE" => Method::DELETE,
    other => return Err(CanvasError::BadRequest { message: format!("method {other}") }),
  };
  let url = api_url(&path, query.as_deref().unwrap_or_default())?;
  let first = send_signed_in(&app, &state.0, method.clone(), url.clone(), body.clone()).await;
  // The app often starts signed out of Canvas: sign in behind the page, then ask again.
  #[cfg(desktop)]
  if matches!(first, Err(CanvasError::CanvasSignedOut { .. })) && crate::pane::sign_in_quietly(&app).await {
    return send_signed_in(&app, &state.0, method, url, body).await;
  }
  first
}

async fn send_signed_in(
  app: &AppHandle,
  client: &reqwest::Client,
  method: Method,
  url: Url,
  body: Option<Value>,
) -> Result<ApiResponse, CanvasError> {
  let cookies = window_cookies(app).await?;
  if cookies.is_empty() {
    return Err(CanvasError::CanvasSignedOut { message: "not signed in to Canvas".into() });
  }
  send(client, &cookies, method, url, body).await
}

#[cfg(test)]
mod tests {
  use super::*;

  #[test]
  fn api_paths_stay_under_api_v1_on_canvas() {
    let q = vec![("include[]".to_string(), "total_scores".to_string()), ("include[]".to_string(), "term".to_string())];
    assert_eq!(
      api_url("/api/v1/users/self/courses", &q).unwrap().as_str(),
      "https://american-heritage.instructure.com/api/v1/users/self/courses?include%5B%5D=total_scores&include%5B%5D=term"
    );
    // A `next` link carries its own query.
    assert_eq!(
      api_url("/api/v1/conversations?page=2&per_page=10", &[]).unwrap().as_str(),
      "https://american-heritage.instructure.com/api/v1/conversations?page=2&per_page=10"
    );
    for bad in [
      "/api/v1/../login",
      "/api/v1/%2e%2e/login",
      "/login/session_token",
      "//evil.example/api/v1/x",
      "https://evil.example/api/v1/x",
      "/api/v1\\..\\login",
      "api/v1/users/self",
      "/api/v1/x#frag",
      "/API/V1/users",
    ] {
      assert!(matches!(api_url(bad, &[]), Err(CanvasError::BadRequest { .. })), "{bad}");
    }
  }

  #[test]
  fn next_page_links() {
    let link = r#"<https://american-heritage.instructure.com/api/v1/conversations?page=1&per_page=10>; rel="current",<https://american-heritage.instructure.com/api/v1/conversations?page=2&per_page=10>; rel="next",<https://american-heritage.instructure.com/api/v1/conversations?page=1&per_page=10>; rel="first""#;
    assert_eq!(next_page(Some(link)).as_deref(), Some("/api/v1/conversations?page=2&per_page=10"));
    let last = r#"<https://american-heritage.instructure.com/api/v1/x?page=3>; rel="current",<https://american-heritage.instructure.com/api/v1/x?page=1>; rel="first""#;
    assert_eq!(next_page(Some(last)), None);
    assert_eq!(next_page(Some(r#"<https://evil.example/api/v1/x?page=2>; rel="next""#)), None);
    assert_eq!(next_page(None), None);
  }

  #[test]
  fn bodies() {
    assert_eq!(parse_body("while(1);[1,2]"), serde_json::json!([1, 2]));
    assert_eq!(parse_body(r#"{"id":5}"#), serde_json::json!({"id": 5}));
    assert_eq!(parse_body(""), Value::Null);
    assert_eq!(parse_body("<html>oops</html>"), Value::String("<html>oops</html>".into()));
  }

  #[test]
  fn errors_serialize_with_a_code() {
    let e = CanvasError::Http { status: 403, message: "unauthorized".into() };
    assert_eq!(
      serde_json::to_value(&e).unwrap(),
      serde_json::json!({"code": "canvas_error", "status": 403, "message": "unauthorized"})
    );
    let e = CanvasError::CanvasSignedOut { message: "x".into() };
    assert_eq!(serde_json::to_value(&e).unwrap()["code"], "canvas_signed_out");
  }

  #[test]
  fn cookies() {
    let c = |k: &str, v: &str| (k.to_string(), v.to_string());
    let jar = vec![c("log_session_id", "1"), c("_csrf_token", "ab%2Bc%3D%3D"), c("canvas_session", "s")];
    assert_eq!(csrf_token(&jar).as_deref(), Some("ab+c=="));
    assert_eq!(cookie_header(&jar), "log_session_id=1; _csrf_token=ab%2Bc%3D%3D; canvas_session=s");
  }
}
