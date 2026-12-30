// Runs in a hidden copy of Canvas's own grades page (reader.rs) and answers
// with what that page shows, or null until it has worked the total out.
// Canvas fills these in with its own script after the page loads, so an empty
// total means "not yet"; so does one that still holds a hidden "Instructor has
// not posted this grade" tooltip, which Canvas replaces with the number. Text is passed on as is; the portal parses it.
((course, period, since) => {
  // Still the page from before this one was asked for.
  if (performance.timeOrigin < since) return null
  if (!new RegExp(`^/courses/${course}/grades(/|$)`).test(location.pathname)) return null
  if (new URLSearchParams(location.search).get('grading_period_id') !== period) return null
  const text = (el) => (el && !el.firstElementChild ? el.textContent.replace(/\s+/g, ' ').trim() : '')
  const env = window.ENV || {}
  const answer = (more) => JSON.stringify({
    period: env.current_grading_period_id != null && Number(env.current_grading_period_id) ? Number(env.current_grading_period_id) : null,
    total: null, letter: null, hidden: false, groups: {}, dropped: [], ...more,
  })
  // "Calculation of totals has been disabled"
  if (document.getElementById('student-grades-final')) return answer({ hidden: true })
  const rows = [...document.querySelectorAll('.student_assignment.final_grade')]
  if (!rows.length) return null
  const first = (selector, ok) => rows.map((r) => text(r.querySelector(selector))).find((t) => ok.test(t)) || null
  // The total starts out empty; the letter starts out as a dash.
  const total = first('.grade', /./)
  const letter = first('.letter_grade', /[a-z0-9]/i)
  if (!total && !letter) return null
  const groups = {}
  for (const row of document.querySelectorAll('[id^="submission_group-"]')) {
    const t = text(row.querySelector('.grade'))
    if (t) groups[row.id.slice('submission_group-'.length)] = t
  }
  const dropped = [...document.querySelectorAll('.student_assignment.dropped[id^="submission_"]')]
    .map((r) => Number(r.id.slice('submission_'.length))).filter(Number.isFinite)
  return answer({ total, letter, groups, dropped })
})(__COURSE__, __PERIOD__, __SINCE__)
