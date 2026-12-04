# Distribution readiness

Status as of 2026-12-04. **Ready for a small internal pilot (unsigned Mac DMG, test-signed Android APK). Not ready
for public or store distribution yet.** The blockers are accounts and signing, unmerged portal work, and a few
decisions only the school can make. The code builds and the main flows work.

Policy, legal and security items below are a summary of public sources, not advice. Confirm them with school
leadership, IT and counsel before acting on them.

## What was built and tested

| Platform | Build | Signed | Tested |
| --- | --- | --- | --- |
| macOS | Universal `.app` + `.dmg` (Apple Silicon + Intel), 18 MB DMG | Ad-hoc only. Gatekeeper rejects it on other Macs until "Open Anyway" | Release build, live: Microsoft sign-in in the window, Canvas signed in as the student without typing, Canvas Inbox and My Grades, sign-out |
| Android | Universal APK + AAB (arm64-v8a, armeabi-v7a), targetSdk 37, minSdk 24 | Test-build key (`CN=AHS App test builds`), not a Play upload key | Built only. **Not yet run on a device** |
| iOS | Not built: `src-tauri/gen/apple` doesn't exist (`npx tauri ios init` needs the Apple Developer Team ID) | – | – |
| Windows | Not built (needs a Windows machine or CI) | – | – |

Build commands are in the README ("Sharing test builds").

## Blockers before any wider release

### 1. The app must ship merged portal code
`web/` is built into the app, so the app ships whatever commit `web/` points at. Today that is the unmerged
`david/canvas-in-app` branch (portal PR #175, stacked on #168).
- Merge portal #168, then #175. Run `npm run sync` so `web/` points at portal `main`, then rebuild.
- Apply migration `279_student_canvas_inbox_grades.sql` (student menu entries), after re-running
  `./scripts/next-migration.sh`.
- Decide whether American Fork students get the portal STUDENT role. Canvas features are student-only, and AF
  students don't appear to get it automatically.
- `canvas-notify` runs only once its GitHub workflow is on `main`, with `CRON_SECRET` and `SUPABASE_ANON_KEY` set
  in the repo's Actions secrets.

### 2. Canvas admin-token follow-up (security)
The old My Classes "launch" signed students in to Canvas as the admin token's owner. It is fixed and deployed.
Before rollout: find out who received admin sessions, rotate `CANVAS_API_TOKEN`, and sign its owner out of all
Canvas sessions. See portal PR #175.

### 3. Developer accounts and signing (school decisions and paperwork)
- **Apple:** enroll the school as an organization in the Apple Developer Program. Accredited schools and nonprofits
  that sell nothing can have the fee waived
  ([fee waiver](https://developer.apple.com/help/account/membership/fee-waivers/)). Then:
  - **Mac, outside the App Store:** a Developer ID Application certificate (only the Account Holder can create it),
    hardened runtime, notarization and stapling
    ([Developer ID](https://developer.apple.com/developer-id/),
    [notarization](https://developer.apple.com/documentation/security/notarizing-macos-software-before-distribution)).
    Tauri signs and notarizes during `tauri build` when `APPLE_SIGNING_IDENTITY` and the notarization credentials
    are set.
  - **iOS:** the Team ID, then `npx tauri ios init` and TestFlight.
- **Google Play:** use an **organization** developer account. Personal accounts created after Nov 2023 must run a
  12-tester, 14-day closed test before publishing
  ([Google](https://support.google.com/googleplay/android-developer/answer/14151465)). Create a real upload key
  and enroll in Play App Signing. The current key in `~/.ahs-app-keys/` is for test builds only.
- **Windows:** sign every installer. EV certificates no longer skip SmartScreen, and reputation builds over weeks
  of clean installs
  ([SmartScreen](https://learn.microsoft.com/en-us/windows/apps/package-and-deploy/smartscreen-reputation)).
  Microsoft's Artifact Signing (formerly Trusted Signing, about $9.99/month, paid Azure subscription, 1–30
  business days of identity validation) is the simplest option
  ([quickstart](https://learn.microsoft.com/en-us/azure/artifact-signing/quickstart)). Intune can push the app to
  school PCs, and a Microsoft Store listing avoids SmartScreen for families.

### 4. Microsoft sign-in inside the app (IT check)
Canvas signs in without typing because the app's Microsoft sign-in happens in its own window. Microsoft
discourages sign-in in embedded webviews: single sign-on and Conditional Access are designed for the system browser
and MSAL ([Microsoft](https://learn.microsoft.com/en-us/entra/identity-platform/support-fido2-authentication)).
Expect these to fail in the app:
- Conditional Access policies that require a compliant or registered device, on personal devices
  ([Android](https://learn.microsoft.com/en-us/entra/msal/android/single-sign-on),
  [Apple SSO plug-in](https://learn.microsoft.com/en-us/entra/identity-platform/apple-sso-plugin)).
- Passkeys and FIDO2 keys on Apple platforms. A WKWebView can only use passkeys for the app's own associated
  domains ([Apple](https://developer.apple.com/documentation/authenticationservices/supporting-passkeys)).

Actions:
- IT confirms which Conditional Access policies apply to students and staff.
- Test password + MFA, passkeys, and managed vs. personal devices on each platform.
- Keep a fallback: portal sign-in in the system browser (the earlier design), in which case Canvas asks for the
  Microsoft password once inside the app.

### 5. Store policies
- **Apple 4.2 (minimum functionality):** apps must go beyond a repackaged website
  ([guidelines](https://developer.apple.com/app-store/review/guidelines/)). The native Canvas Inbox and Grades,
  OS notifications and in-app Canvas are the case for approval. Reviewers need a working demo account
  (Guideline 2.1). Make a reviewer Microsoft account plus a Canvas sandbox with no real student data.
- **Apple 5.2.2 / Google's webview rule:** showing a third party's service needs its permission. Check that the
  school's Instructure agreement covers showing Canvas in the app with an injected theme. The portal is the
  school's own, so it isn't an issue
  ([Google Families/webview policy](https://support.google.com/googleplay/android-developer/answer/9893335)).
- **Sign in with Apple** isn't required: education apps that need an existing school account are exempt (4.8).
- **Privacy policy:** required by both stores, linked in the listing and inside the app (the Account page has one;
  confirm it covers Canvas and notifications). Also Apple's privacy details and Google's Data safety form, which
  must declare data handled in webviews the app controls
  ([Data safety](https://support.google.com/googleplay/android-developer/answer/10787469)).
- **Children under 13:** if the declared audience includes them, Google's Families policy applies (no advertising
  ID, approved SDKs only, accurate privacy policy).
- **Target API:** Play requires API 36 for new apps and updates. The app targets 37
  ([target SDK](https://developer.android.com/google/play/requirements/target-sdk)).

**Which route:**

| Audience | Apple | Google |
| --- | --- | --- |
| School-managed iPads/Macs/Chromebooks/Android | Custom App through Apple School Manager + MDM (private, still reviewed) ([Apple](https://developer.apple.com/support/volume-purchase-and-custom-apps/)) | Managed Google Play private app ([Google](https://support.google.com/googleplay/android-developer/answer/9874937)) |
| Families' own phones | Public or Unlisted App Store listing ([Unlisted](https://developer.apple.com/support/unlisted-app-distribution/)) | Public Play listing |

### 6. Student data (leadership and counsel)
- FERPA applies to schools that receive Department of Education funds; many private schools don't
  ([ED](https://studentprivacy.ed.gov/faq/which-educational-agencies-or-institutions-does-ferpa-apply)).
- COPPA covers commercial operators; many nonprofits aren't covered, but Instructure and Microsoft are
  ([FTC FAQ](https://www.ftc.gov/business-guidance/resources/complying-coppa-frequently-asked-questions)).
- Utah Code 53E-9 lists public education entities. Whether it reaches private schools is unconfirmed for the
  2026 text; its terms are still a sensible benchmark.
- On the device, the app keeps the student's Canvas and Microsoft session cookies. Sign-out clears them. Canvas
  pages, messages and grades are fetched live and not stored by the app. Notification titles (no message bodies or
  scores) can show on lock screens.

## App gaps to close before a public release
- **No auto-updater.** Desktop users stay on the version they installed. Add `tauri-plugin-updater` with signed
  update manifests, or rely on the stores, Intune or MDM.
- **No Content Security Policy** (`app.security.csp` is null). Consider one for the bundled portal; check it
  against Supabase, Canvas iframes and the injected scripts.
- **Notifications** reach phones only while the app is open. Notifications with the app closed need FCM/APNs.
- **Downloads** that the portal generates in the page (CSV, Excel) don't save on Android or iOS.
- **Version** is 0.1.0 / Android versionCode 1000. Set a release numbering scheme before the first store upload.
- **Testing:** Android on real devices, iOS once it builds, Windows, the portal's new pages in light/dark mode
  and at 390 px, and `canvas-notify` against live Canvas (`dry_run` as an admin).

## Suggested order
1. **This week (pilot):** merge #168/#175, point `web/` at `main`, rebuild. Share the unsigned DMG and test APK
   with a few staff and students using the README steps, and collect feedback. Do the Canvas token follow-up.
2. **Accounts:** Apple organization enrollment (+ fee waiver), Google Play organization account, Windows signing.
   These take days to weeks, so start them now.
3. **Signed betas:** notarized Mac DMG, Play internal testing track, TestFlight.
4. **Decide the route** (managed devices vs. public listings) and the under-13 question, write the privacy policy
   and store forms, then submit.
