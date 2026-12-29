# AHS App

The American Heritage Schools app for macOS, Windows, iOS and Android. It is the
portal (`app.americanheritage.org`) running inside a native [Tauri 2](https://v2.tauri.app)
shell. There is no separate app codebase to keep in step with the website: `web/`
is the portal repository itself, built exactly as Cloudflare Pages builds it.

It replaces the earlier native Android (Kotlin/Compose) app, which is still in this
repo's history on `main` at `b31d4f9`.

## Updating from the website

```sh
npm run sync        # pull the portal's latest main into web/ and list what changed
npm run app:build   # build the desktop app with it
git commit -am "Portal <short sha>"   # records which portal version this build ships
```

## Layout

```
web/                    git submodule: American-Heritage-Schools/app.americanheritage.org
web.env                 build-time NEXT_PUBLIC_* values (publishable only)
scripts/web.mjs         sync / dev / build for web/ (installs its deps when the lockfile changes)
src-tauri/
  src/lib.rs            window, sign-in, Canvas sign-in/out, notifications, downloads
  src/links.rs          which URLs stay in the app (unit tested: npm test)
  src/canvas.rs         Canvas API calls with the window's own Canvas session
  src/bridge.js         injected on portal pages: sends outside links to the browser
  src/canvas.js         injected on Canvas pages: AHS theme, AHS bar, outside links
  tauri.conf.json       app id org.americanheritageschool.app, ahsapp:// deep link
  gen/android           generated Android Studio project
  gen/apple             generated Xcode project (after `npx tauri ios init`)
store-assets/           source artwork; icons come from play-icon-512.png
```

## Run

| Command | What it does |
| --- | --- |
| `npm run app` | Desktop app against the portal's dev server, reloading on edits in `web/` |
| `npm run android` | Android emulator or USB device |
| `npm run ios` | iOS simulator (needs full Xcode and `npx tauri ios init` once) |
| `npm run app:build` | Release desktop bundle in `src-tauri/target/release/bundle/` |
| `npm run android:build` | Release APK/AAB |
| `npm test` | Link-handling unit tests |

## Sharing test builds

What's still needed before store or public distribution: [DISTRIBUTION.md](DISTRIBUTION.md).

```sh
npx tauri build --target universal-apple-darwin --bundles dmg   # Mac (Apple Silicon + Intel)
npx tauri android build --apk --target aarch64 --target armv7     # Android phones
```

- **macOS**: no Developer ID certificate yet, so the DMG is unsigned. The first time,
  people open it, get blocked, then allow it in System Settings → Privacy & Security →
  "Open Anyway". Signing and notarizing with the school's Apple Developer team
  removes that step.
- **Android**: release APKs are signed when `src-tauri/gen/android/keystore.properties`
  exists (git-ignored; format in `app/build.gradle.kts`). The current one points at a
  test-build key in `~/.ahs-app-keys/`, not a Google Play upload key. People install
  the APK after allowing "Install unknown apps" for their browser or Files app.
- **iOS**: needs the Apple Developer Team ID (TestFlight); not set up yet.

## How the app differs from the website

The portal code is not changed for the app; these behaviours live in `src-tauri/`.

- **Microsoft sign-in** happens in the app window, so the window keeps the Microsoft
  session (that is what signs Canvas in, below). When the portal starts sign-in, the
  app swaps Supabase's return address for `ahsapp://auth-callback` (already on
  Supabase's redirect allowlist) and catches that return in the window, loading the
  portal's own `/auth/callback` page. During `npm run app` the return goes to
  `http://localhost:3000` instead, which works only if Supabase allows that address
  (it does if portal developers sign in locally). Family email-code sign-in needs
  nothing special. Signing out of the portal also clears the window's Canvas and
  Microsoft cookies (shared devices).
- **Canvas** (`american-heritage.instructure.com`) opens inside the app, restyled with
  AHS colors and an AHS bar (back to the app, Inbox, Grades). It signs in through
  Canvas's own "Sign in with School Email" (SAML via the school's Microsoft tenant):
  the app skips Instructure's login picker to `/login/saml/2355`, and the Microsoft
  session from the app's sign-in completes it without typing. Canvas's Inbox and
  grades pages open the portal's own versions (`/app/student/inbox`,
  `/app/student/grades`), which read Canvas through the app (`canvas_api`) with the
  window's Canvas session, never the school's admin token.
  **Never** sign anyone in with Canvas `/login/session_token` minted by an admin
  token: Canvas signs that session in as the token's owner.
- **Notifications**: new portal notifications (including Canvas activity from the
  portal's `canvas-notify` job) show as system notifications while the app runs.
- **Outside links** (other sites, mail, phone, `target="_blank"`, `window.open`) open
  with the system. The window has no address bar or back button.
- **Downloads** on desktop save to Downloads and are shown in Finder/Explorer.

### Portal code that must know about the app

Links meant for other people (share links, survey and onboarding links, links in
notification emails) are built in the portal from the page's origin, which in the app
is `tauri://localhost`. `src/lib/public-origin.ts` in the portal (`publicOrigin()`)
returns the live site's address there instead; use it for any new link that leaves
the device.

## Known gaps

- iOS: not built yet; needs full Xcode installed.
- Downloads on phones: exports that build files in the browser (CSV, Excel) don't save
  on Android or iOS yet.
- Outside sign-in round trips started by the portal itself (e.g. the media importer's
  authorize link) open in the browser and finish there, not in the app.
- Notifications reach phones only while the app is open; notifications with the app
  closed need FCM/APNs push.
- The in-window `ahsapp://auth-callback` return is used only by release builds
  (`npm run app` returns to localhost); test a release build before shipping.
