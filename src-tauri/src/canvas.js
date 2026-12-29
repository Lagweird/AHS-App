// Injected into every page of the app window before the page's own scripts;
// acts only on the school's Canvas (top frame). Three jobs:
//
// 1. Theme: AHS colors through Canvas's own brand variables (CSS custom
//    properties for classic pages, CANVAS_ACTIVE_BRAND_VARIABLES for the
//    InstUI/React pages), plus a light layer of AHS shapes and type.
// 2. The AHS bar on top: back to the app, plus our Inbox and Grades. The app
//    window has no address bar or back button, so Canvas needs a way home.
// 3. Outside links open with the system. Canvas is a remote origin and can't
//    call the app's commands, so it asks by navigating to ahsapp://open?url=…
//    and the shell (links.rs) turns that into the action.
//
// Canvas pages that the app replaces (Inbox, Grades) are redirected by the
// shell before they load, not here. Sign-in is Canvas's own Microsoft login.
;(() => {
  if (window.top !== window || location.protocol !== 'https:' || location.hostname !== '__CANVAS_HOST__') return

  // Beside the portal's sidebar (pane.rs): the way home is already on screen.
  const IN_PANE = __IN_PANE__
  const PATRIOT = 'data:image/png;base64,__PATRIOT_PNG__'
  const portal = (path) => 'ahsapp://portal' + path

  // AHS tokens (web/src/app/globals.css). Canvas has no dark mode, so these
  // are the light values; the bar is Heritage navy in both modes, as in the app.
  const T = {
    blue: '#1B2A57',
    blueBright: '#243B7A',
    blueDark: '#131E3F',
    gold: '#D4AF37',
    navy900: '#0B1220',
    surface: '#F8FAFC',
    subtle: '#F1F5F9',
    border: '#E2E8F0',
    text: '#0B1220',
    text2: '#475569',
    red: '#C1272D',
  }

  // ── 1a. InstUI pages read this once at startup; Canvas assigns it in an
  // inline script, so merge ours in as it's set.
  const BRAND = {
    'ic-brand-primary': T.blue,
    'ic-brand-font-color-dark': T.text,
    'ic-link-color': T.blueBright,
    'ic-brand-button--primary-bgd': T.blue,
    'ic-brand-button--primary-text': '#FFFFFF',
    'ic-brand-button--secondary-bgd': T.text2,
    'ic-brand-button--secondary-text': '#FFFFFF',
    'ic-brand-global-nav-bgd': T.navy900,
    'ic-brand-global-nav-ic-icon-svg-fill': '#FFFFFF',
    'ic-brand-global-nav-ic-icon-svg-fill--active': T.blue,
    'ic-brand-global-nav-menu-item__text-color': '#FFFFFF',
    'ic-brand-global-nav-menu-item__text-color--active': T.blue,
    'ic-brand-global-nav-avatar-border': T.gold,
    'ic-brand-global-nav-menu-item__badge-bgd': T.gold,
    'ic-brand-global-nav-menu-item__badge-text': T.navy900,
    'ic-brand-global-nav-logo-bgd': T.navy900,
  }
  try {
    let brand
    Object.defineProperty(window, 'CANVAS_ACTIVE_BRAND_VARIABLES', {
      configurable: true,
      enumerable: true,
      get: () => brand,
      set: (v) => { brand = Object.assign({}, v, BRAND) },
    })
  } catch (e) {
    console.warn('[ahs-app] brand variables', e)
  }

  // ── 1b. Classic pages: Canvas's brand stylesheet sets the same names on
  // :root; `!important` wins over it whichever loads last.
  const vars = Object.entries({
    ...BRAND,
    'ic-brand-primary-darkened-5': T.blueDark,
    'ic-brand-primary-darkened-10': T.blueDark,
    'ic-brand-primary-darkened-15': T.navy900,
    'ic-brand-primary-lightened-5': T.blueBright,
    'ic-brand-primary-lightened-10': T.blueBright,
    'ic-brand-primary-lightened-15': '#3A4F8F',
    'ic-brand-button--primary-bgd-darkened-5': T.blueDark,
    'ic-brand-button--primary-bgd-darkened-15': T.navy900,
    'ic-brand-button--secondary-bgd-darkened-5': '#3B475A',
    'ic-brand-button--secondary-bgd-darkened-15': '#2D3747',
    'ic-brand-font-color-dark-lightened-15': '#1E293B',
    'ic-brand-font-color-dark-lightened-28': T.text2,
    'ic-link-color-darkened-10': T.blue,
    'ic-link-color-lightened-10': '#3A4F8F',
  }).map(([k, v]) => `--${k}: ${v} !important;`).join('\n')

  const CSS = `
:root:root { ${vars} --ahs-bar: ${IN_PANE ? '0px' : 'calc(48px + env(safe-area-inset-top, 0px))'}; }

/* Type: the app's system stack (Inter where installed). */
html.ahs-app body, html.ahs-app button, html.ahs-app input, html.ahs-app select, html.ahs-app textarea {
  font-family: Inter, ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif;
}
html.ahs-app body { background: ${T.surface}; color: ${T.text}; }
html.ahs-app #main, html.ahs-app #content-wrapper { background: transparent; }

/* ── The AHS bar ── */
#ahs-app-bar {
  position: fixed; top: 0; left: 0; right: 0; z-index: 10000;
  height: var(--ahs-bar); padding-top: env(safe-area-inset-top, 0px); box-sizing: border-box;
  display: flex; align-items: center; gap: 4px; padding-left: 8px; padding-right: 8px;
  background: hsl(225 53% 22% / 0.94);
  -webkit-backdrop-filter: blur(16px) saturate(150%); backdrop-filter: blur(16px) saturate(150%);
  color: #fff; font: 500 14px/1 Inter, ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, sans-serif;
}
#ahs-app-bar::after {
  content: ''; position: absolute; left: 0; right: 0; bottom: 0; height: 1px;
  background: linear-gradient(90deg, hsl(46 65% 52% / 0) 0%, hsl(46 65% 52% / .5) 20%, hsl(46 65% 52% / .5) 80%, hsl(46 65% 52% / 0) 100%);
}
#ahs-app-bar a {
  display: inline-flex; align-items: center; gap: 6px; height: 40px; padding: 0 10px; border-radius: 8px;
  color: rgba(255,255,255,.9); text-decoration: none; white-space: nowrap;
  transition: background-color 150ms cubic-bezier(.2,0,0,1), color 150ms cubic-bezier(.2,0,0,1);
}
#ahs-app-bar a:hover { background: rgba(255,255,255,.1); color: #fff; }
#ahs-app-bar a:focus-visible { outline: 2px solid hsl(46 65% 52% / .6); outline-offset: 1px; }
#ahs-app-bar img { width: 28px; height: 28px; object-fit: contain; }
#ahs-app-bar svg { width: 18px; height: 18px; flex: none; }
#ahs-app-bar .ahs-title { font-weight: 600; letter-spacing: .01em; }
#ahs-app-bar .ahs-title small { display: block; font-size: 11px; font-weight: 500; color: hsl(46 65% 62%); margin-top: 2px; }
#ahs-app-bar .ahs-spacer { flex: 1; }
@media (max-width: 420px) { #ahs-app-bar .ahs-label { display: none; } }

/* Make room for it: classic layout, the fixed global nav, the phone header. */
html.ahs-app body { padding-top: var(--ahs-bar) !important; }
html.ahs-app .ic-app-header { top: var(--ahs-bar) !important; height: calc(100% - var(--ahs-bar)) !important; }
html.ahs-app #mobile-header, html.ahs-app .mobile-header { top: var(--ahs-bar) !important; }
html.ahs-app .ic-app-header__logomark-container { display: none; }

/* ── Global nav: navy rail, active item marked in gold ── */
html.ahs-app .ic-app-header__menu-list-item--active { box-shadow: inset 3px 0 0 ${T.gold}; }
html.ahs-app .ic-app-header__menu-list-item--active .ic-app-header__menu-list-link { background: #fff; }

/* ── Shapes: AHS radius and soft shadows ── */
html.ahs-app .Button, html.ahs-app .btn, html.ahs-app button[class*="Button"] { border-radius: 8px; }
html.ahs-app .Button--primary, html.ahs-app .btn-primary { box-shadow: 0 2px 4px rgba(11,18,32,.08); }
html.ahs-app .ic-DashboardCard {
  border-radius: 12px; overflow: hidden; border: 1px solid ${T.border};
  box-shadow: 0 8px 24px rgba(11,18,32,.06);
  transition: box-shadow 250ms cubic-bezier(.2,0,0,1), transform 250ms cubic-bezier(.2,0,0,1);
}
html.ahs-app .ic-DashboardCard:hover { box-shadow: 0 20px 40px rgba(11,18,32,.10); transform: translateY(-1px); }
html.ahs-app .ic-DashboardCard__header_hero { opacity: .92; }
html.ahs-app .ic-Dashboard-header__layout, html.ahs-app .ic-app-nav-toggle-and-crumbs {
  border-bottom-color: ${T.border};
}
html.ahs-app .ic-Dashboard-header__title, html.ahs-app h1.screenreader-only + h2, html.ahs-app .page-title {
  color: ${T.blue}; letter-spacing: -.01em;
}
html.ahs-app .ic-Super-toggle__switch, html.ahs-app .ic-Form-control { border-radius: 8px; }

/* Course navigation: brand blue for the current page, gold hover rule. */
html.ahs-app #section-tabs li a.active { border-left-color: ${T.blue}; color: ${T.blue}; }
html.ahs-app #section-tabs li a:hover { border-left-color: ${T.gold}; }

/* Sidebar to-do and right column cards. */
html.ahs-app #right-side .Sidebar__TodoListContainer,
html.ahs-app #right-side .events_list,
html.ahs-app #right-side .coming_up { border-radius: 12px; }

/* Links */
html.ahs-app a { text-underline-offset: 2px; }

@media print { #ahs-app-bar { display: none; } html.ahs-app body { padding-top: 0 !important; } }
`

  const style = document.createElement('style')
  style.id = 'ahs-app-theme'
  style.textContent = CSS
  document.documentElement.classList.add('ahs-app')
  document.documentElement.appendChild(style)

  // ── 2. The AHS bar.
  const icon = (d) => `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${d}</svg>`
  const ICONS = {
    back: icon('<path d="m15 18-6-6 6-6"/>'),
    inbox: icon('<path d="M22 12h-6l-2 3h-4l-2-3H2"/><path d="M5.45 5.11 2 12v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-6l-3.45-6.89A2 2 0 0 0 16.76 4H7.24a2 2 0 0 0-1.79 1.11z"/>'),
    grades: icon('<path d="M3 3v18h18"/><path d="m19 9-5 5-4-4-3 3"/>'),
  }

  function addBar() {
    if (IN_PANE) { document.head?.appendChild(style); return }
    if (document.getElementById('ahs-app-bar')) return
    const bar = document.createElement('nav')
    bar.id = 'ahs-app-bar'
    bar.setAttribute('aria-label', 'American Heritage app')
    bar.innerHTML = `
      <a href="${portal('/app')}" aria-label="Back to the AHS app">${ICONS.back}<img src="${PATRIOT}" alt=""></a>
      <span class="ahs-title">Canvas<small>American Heritage</small></span>
      <span class="ahs-spacer"></span>
      <a href="${portal('/app/student/inbox')}">${ICONS.inbox}<span class="ahs-label">Inbox</span></a>
      <a href="${portal('/app/student/grades')}">${ICONS.grades}<span class="ahs-label">Grades</span></a>`
    document.body.prepend(bar)
    // Canvas re-renders parts of <head>; keep the theme last so it still wins.
    document.head?.appendChild(style)
  }
  if (document.body) addBar()
  else document.addEventListener('DOMContentLoaded', addBar, { once: true })

  // ── 3. Outside links → the system. Same-host links, downloads and links
  // Canvas already handled are left alone.
  const SYSTEM = new Set(['http:', 'https:', 'mailto:', 'tel:', 'sms:'])
  window.addEventListener('click', (event) => {
    if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey) return
    const link = event.target instanceof Element ? event.target.closest('a[href]') : null
    if (!link || link.hasAttribute('download') || link.closest('#ahs-app-bar')) return
    let url
    try {
      url = new URL(link.getAttribute('href'), document.baseURI)
    } catch {
      return
    }
    if (!SYSTEM.has(url.protocol) || url.host === location.host) return
    event.preventDefault()
    location.href = 'ahsapp://open?url=' + encodeURIComponent(url.href)
  })
})()
