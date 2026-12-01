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
  src/lib.rs            window, sign-in hand-off, downloads
  src/links.rs          which URLs stay in the app (unit tested: npm test)
  src/bridge.js         injected script: sends outside links to the browser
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

- **Microsoft sign-in** opens in the system browser. When the portal starts sign-in,
  the app swaps Supabase's return address for `ahsapp://auth-callback` (already on
  Supabase's redirect allowlist), and the browser hands the code back to the portal's
  own `/auth/callback` page inside the app. During `npm run app` sign-in stays in the
  window instead, returning to `http://localhost:3000`, which works only if Supabase
  allows that address (it does if portal developers sign in locally).
  Family email-code sign-in needs nothing special.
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
