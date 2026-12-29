// Injected into the app's main frame before the portal's own scripts.
//
// The app window has no address bar or back button, so links that leave the
// portal (other sites, mail, phone) open with the system instead of replacing
// the app. Clicks the portal already handled (preventDefault) and same-origin
// links are left alone, so Next.js routing is untouched.
;(() => {
  if (window.top !== window) return
  // Portal pages only (tauri://localhost, http(s)://tauri.localhost, the dev
  // server). Canvas and other https pages are a remote origin that can't call
  // the app's commands; canvas.js handles Canvas.
  if (location.protocol === 'https:' && location.hostname !== 'tauri.localhost') return
  const stay = new Set(['blob:', 'data:', 'about:', 'javascript:'])

  window.addEventListener('click', (event) => {
    if (event.defaultPrevented || event.button !== 0) return
    const link = event.target instanceof Element ? event.target.closest('a[href]') : null
    if (!link || link.hasAttribute('download')) return

    let url
    try {
      url = new URL(link.getAttribute('href'), document.baseURI)
    } catch {
      return
    }
    if (stay.has(url.protocol) || url.origin === location.origin) return

    event.preventDefault()
    window.__TAURI_INTERNALS__.invoke('open_external', { url: url.href }).catch((e) => {
      console.warn('[ahs-app] could not open', url.href, e)
    })
  })
})()
