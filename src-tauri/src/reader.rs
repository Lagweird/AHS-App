//! Reads grades off Canvas's own grades page (desktop only).
//!
//! Canvas works the total out in the page itself: which grading period, which
//! scores are dropped, what a teacher set by hand. Its API can answer with a
//! different number, so the page is what decides. Each class's page is opened
//! in a hidden webview with the student's own Canvas session, read
//! (read-grades.js), and moved on from. Nothing is clicked or sent.

use std::collections::HashSet;
use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use serde_json::Value;
use tauri::webview::WebviewBuilder;
use tauri::{AppHandle, LogicalPosition, LogicalSize, Manager, Url, Webview, WebviewUrl};
use tokio::sync::{Semaphore, oneshot};

use crate::canvas::CanvasError;
use crate::{MAIN, links};

/// Pages read at the same time.
const READERS: usize = 3;
const GIVE_UP: Duration = Duration::from_secs(25);
/// Hidden pages are closed once nothing has been read for this long.
const IDLE: Duration = Duration::from_secs(20);

static TURNS: Semaphore = Semaphore::const_new(READERS);
static BUSY: Mutex<[bool; READERS]> = Mutex::new([false; READERS]);
/// Readers Canvas sent somewhere else: to sign in, or away from the grades.
static SENT_AWAY: Mutex<Option<HashSet<(usize, bool)>>> = Mutex::new(None);
static USES: AtomicU64 = AtomicU64::new(0);

/// Webviews don't call animation frames in a hidden page, and a page that
/// waits for one would never finish.
const DRAW_WHILE_HIDDEN: &str = "window.requestAnimationFrame = (f) => setTimeout(() => f(performance.now()), 16); window.cancelAnimationFrame = (id) => clearTimeout(id)";

fn label(n: usize) -> String {
  format!("grades-{n}")
}

/// A reader slot, given back when dropped (also when a read is cancelled).
struct Slot(usize);
impl Slot {
  fn take() -> Self {
    let mut busy = BUSY.lock().unwrap();
    let n = busy.iter().position(|b| !b).expect("a free reader for every permit");
    busy[n] = true;
    Slot(n)
  }
}
impl Drop for Slot {
  fn drop(&mut self) {
    BUSY.lock().unwrap()[self.0] = false;
  }
}

fn grades_url(course: u64, period: Option<u64>) -> Url {
  let mut url = Url::parse(links::CANVAS_ORIGIN).expect("static origin");
  url.set_path(&format!("/courses/{course}/grades"));
  if let Some(p) = period {
    url.query_pairs_mut().append_pair("grading_period_id", &p.to_string());
  }
  url
}

#[derive(Debug, PartialEq)]
enum Step {
  Allow,
  /// Not the student's grades: Canvas wants a sign-in (true) or refused (false).
  Away(bool),
  /// A frame inside the page (help widgets, analytics): not needed.
  Ignore,
}

fn step(url: &Url) -> Step {
  if url.scheme() == "about" {
    return Step::Allow;
  }
  if !links::is_canvas(url) {
    return Step::Ignore;
  }
  let parts: Vec<_> = url.path().split('/').filter(|p| !p.is_empty()).collect();
  match parts.as_slice() {
    ["courses", _, "grades", ..] => Step::Allow,
    ["login", ..] => Step::Away(true),
    [] | ["courses", _] => Step::Away(false),
    _ => Step::Ignore,
  }
}

/// `since`: when the page was asked for, in milliseconds since 1970.
fn read_script(course: u64, period: Option<u64>, since: u128) -> String {
  let period = period.map_or("null".to_string(), |p| format!("'{p}'"));
  include_str!("read-grades.js").replace("__COURSE__", &course.to_string()).replace("__PERIOD__", &period).replace("__SINCE__", &since.to_string())
}

fn sent_away(n: usize) -> Option<bool> {
  let mut set = SENT_AWAY.lock().unwrap();
  let set = set.get_or_insert_with(HashSet::new);
  [true, false].into_iter().find(|login| set.remove(&(n, *login)))
}

fn failed(message: impl ToString) -> CanvasError {
  CanvasError::Network { message: message.to_string() }
}

/// Opens `url` in reader `n`, creating it (hidden) the first time.
fn open(app: &AppHandle, n: usize, url: Url) -> Result<Webview, CanvasError> {
  sent_away(n);
  if let Some(reader) = app.get_webview(&label(n)) {
    reader.navigate(url).map_err(failed)?;
    return Ok(reader);
  }
  let window = app.get_window(MAIN).ok_or_else(|| failed("no window"))?;
  let builder = WebviewBuilder::new(label(n), WebviewUrl::External(url))
    .focused(false)
    .initialization_script(DRAW_WHILE_HIDDEN)
    .on_navigation(move |url| match step(url) {
      Step::Allow => true,
      Step::Ignore => false,
      Step::Away(login) => {
        SENT_AWAY.lock().unwrap().get_or_insert_with(HashSet::new).insert((n, login));
        false
      }
    })
    .on_new_window(|_, _| tauri::webview::NewWindowResponse::Deny)
    .on_download(|_, _| false);
  let reader = window.add_child(builder, LogicalPosition::new(0.0, 0.0), LogicalSize::new(1100.0, 800.0)).map_err(failed)?;
  reader.hide().map_err(failed)?;
  Ok(reader)
}

/// Runs `js` and waits (briefly: a page being replaced may never answer).
pub(crate) async fn ask(reader: &Webview, js: String) -> Option<Value> {
  let (tx, rx) = oneshot::channel();
  let tx = Mutex::new(Some(tx));
  reader
    .eval_with_callback(js, move |answer| {
      if let Some(tx) = tx.lock().unwrap().take() {
        let _ = tx.send(answer);
      }
    })
    .ok()?;
  let raw = tokio::time::timeout(Duration::from_secs(2), rx).await.ok()?.ok()?;
  parse(&raw)
}

/// Scripts can answer with JSON text, which the webview wraps as a JSON string.
fn parse(raw: &str) -> Option<Value> {
  match serde_json::from_str(raw).ok()? {
    Value::String(inner) => serde_json::from_str(&inner).ok(),
    Value::Null => None,
    v => Some(v),
  }
}

/// What Canvas's grades page shows for a class: `{ period, total, letter,
/// hidden, groups: { id: text }, dropped: [assignment id] }`.
#[tauri::command]
pub async fn canvas_page_grade(app: AppHandle, course: u64, period: Option<u64>) -> Result<Value, CanvasError> {
  let first = read_page(&app, course, period).await;
  if matches!(first, Err(CanvasError::CanvasSignedOut { .. })) && crate::pane::sign_in_quietly(&app).await {
    return read_page(&app, course, period).await;
  }
  first
}

async fn read_page(app: &AppHandle, course: u64, period: Option<u64>) -> Result<Value, CanvasError> {
  let _turn = TURNS.acquire().await.map_err(failed)?;
  let slot = Slot::take();
  let since = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis();
  let reader = open(app, slot.0, grades_url(course, period))?;
  let script = read_script(course, period, since);
  let read = async {
    loop {
      tokio::time::sleep(Duration::from_millis(200)).await;
      match sent_away(slot.0) {
        Some(true) => return Err(CanvasError::CanvasSignedOut { message: "Canvas asked to sign in".into() }),
        Some(false) => return Err(CanvasError::Http { status: 403, message: "Canvas doesn't show grades for this class".into() }),
        None => {}
      }
      if let Some(found) = ask(&reader, script.clone()).await {
        return Ok(found);
      }
    }
  };
  let result = tokio::time::timeout(GIVE_UP, read).await.unwrap_or_else(|_| {
    log::warn!("canvas grades page for class {course} showed no total in {}s", GIVE_UP.as_secs());
    Err(failed("Canvas's grades page took too long"))
  });
  close_when_idle(app);
  result
}

fn close_when_idle(app: &AppHandle) {
  let use_number = USES.fetch_add(1, Ordering::SeqCst) + 1;
  let app = app.clone();
  tauri::async_runtime::spawn(async move {
    tokio::time::sleep(IDLE).await;
    if USES.load(Ordering::SeqCst) == use_number && BUSY.lock().unwrap().iter().all(|b| !b) {
      close(&app);
    }
  });
}

/// Closes the hidden pages (idle, or signing out).
pub fn close(app: &AppHandle) {
  for n in 0..READERS {
    if let Some(reader) = app.get_webview(&label(n))
      && let Err(e) = reader.close()
    {
      log::warn!("could not close a grades reader: {e}");
    }
  }
}

#[cfg(test)]
mod tests {
  use super::*;

  #[test]
  fn only_grades_pages_load() {
    let s = |u: &str| step(&Url::parse(u).unwrap());
    assert_eq!(s("https://american-heritage.instructure.com/courses/5/grades?grading_period_id=2"), Step::Allow);
    assert_eq!(s("https://american-heritage.instructure.com/courses/5/grades/77"), Step::Allow);
    assert_eq!(s("https://american-heritage.instructure.com/login/saml/2355"), Step::Away(true));
    assert_eq!(s("https://american-heritage.instructure.com/courses/5"), Step::Away(false));
    assert_eq!(s("https://american-heritage.instructure.com/"), Step::Away(false));
    assert_eq!(s("https://evil.example/courses/5/grades"), Step::Ignore);
  }

  #[test]
  fn addresses_and_script() {
    assert_eq!(grades_url(5, None).as_str(), "https://american-heritage.instructure.com/courses/5/grades");
    assert_eq!(grades_url(5, Some(0)).as_str(), "https://american-heritage.instructure.com/courses/5/grades?grading_period_id=0");
    assert!(read_script(5, None, 7).trim_end().ends_with("(5, null, 7)"));
    assert!(read_script(5, Some(9), 7).trim_end().ends_with("(5, '9', 7)"));
  }

  #[test]
  fn answers() {
    assert_eq!(parse("null"), None);
    assert_eq!(parse(""), None);
    assert_eq!(parse(r#""{\"total\":\"42%\"}""#).unwrap()["total"], "42%");
    assert_eq!(parse(r#"{"total":"42%"}"#).unwrap()["total"], "42%");
  }
}
