# Appora

**Appora** is a native Android App Store companion built on top of the open-source
[ipatool](https://github.com/majd/ipatool) ecosystem. It turns the command-line
[IPA_Downloader](https://github.com/kda2495/IPA_Downloader) workflow into a complete,
premium Android application: authenticated search, Apple Account management with 2FA,
purchase history, version browsing, bulk acquisition and downloads, a local IPA library,
package inspection, and honest device-compatibility reporting.

Appora is an independent client and is not affiliated with Apple. Apple, App Store,
iPhone, and iPad are trademarks of Apple Inc.

**Current version: 1.0.0** — Created by Nazim Shah ([naxim-labs.netlify.app](https://naxim-labs.netlify.app))

---

## Appora 1.0.0

The first public Appora release packages the current stable Android client for downloading iOS apps as IPA files, managing App Store purchase history, inspecting IPA metadata, and running batch operations. It is distributed as a signed arm64 release APK for Android 10 and newer.

## What's new in 1.6.2

- **The InterruptedIOException crash class is fixed at the engine layer.** The
  crash report from 1.6.1 showed the exact root cause: whenever an engine call
  was cancelled (typing more into the Discover search field, pressing Enter
  while a search was in flight, leaving the Versions/Purchases screen mid-load,
  or the 45-second search cap firing), the process watchdog destroyed the
  engine child while its stdout/stderr reader coroutines were still blocked in
  `readLine()`. Android threw `InterruptedIOException("read interrupted by
  close() on another thread")` inside those reader jobs — and because they ran
  in a standalone scope with no handler, that exception killed the whole app.
  Every engine stream drain is now interruption-safe (a closed stream is the
  expected end of a cancelled call), the readers live in a scope that can
  never crash the process, joins are time-bounded, and a child that dies
  before its password is written no longer fails the call.
- **The download queue is self-healing.** Rows left QUEUED/RUNNING by any
  process death (crash, system kill, update) used to sit at 0% forever: the
  tap was silently answered with "already queued" and no worker was ever
  started for them again. Every enqueue now (re-)schedules its WorkManager job
  (idempotent — KEEP never double-runs a live worker), and a reconciliation
  pass at app start and whenever the Downloads screen is opened revives every
  orphaned row whose work is no longer alive. User-paused rows are never
  auto-resumed.
- **Purchase History downloads are direct.** History items are already
  licensed — that is exactly why they appear there — so the "Acquire
  Licenses" step was removed from that screen entirely, and batch downloads
  are queued straight from the history rows themselves: no license
  re-acquisition, no paid/owned re-validation, no catalog lookup that could
  block or fail the tap. Download works offline-first from the synced
  history.
- **Every download now lands directly in the public Download folder.**
  Finished IPAs are published to `Download/<App>_<version>_<id>.ipa` at the
  root of the device's Downloads folder (MediaStore.Downloads on scoped
  storage — permission-free and reliable on Android 10+), regardless of how
  the download was started: single app, purchase history, batch, or a
  specific version. Concurrent downloads no longer share one notification
  (each gets its own live progress, with Pause/Cancel actions that target
  the right row).
- **All selection bars are floating bottom action bars.** Purchase History,
  Versions, Batch, Popular lists and custom lists: the actions for the
  current selection (Download, Acquire, Versions, Start) are pinned in an
  elevated bar at the bottom of the screen — always reachable without
  scrolling, dynamically shown for the current selection, never overlapping
  content (the lists reserve space for the bar), and every label is
  content-sized and fully visible, with a horizontal-scroll safety net on
  the very narrowest screens.
- **Cropped text eliminated.** The Downloads tabs use a scrollable tab row
  (each tab takes its intrinsic width — "Completed" and its count badge can
  never be squeezed or truncated again), and the same intrinsic-sizing
  pattern was applied to every selection action.
- **A redesigned launcher icon.** A clean three-stroke rounded "A" monogram
  in pure white over a deep blue→indigo→violet gradient with two faint
  aurora sweeps — flat, symmetric, optically centered, and inside the
  adaptive-icon safe zone on every density. Includes a themed (monochrome)
  variant for Android 13+ themed icons.

---

## What's new in 1.6.0

- **The search crashes are fixed at the platform level.** The random crash when
  tapping the Discover search field and the crash when submitting a search were
  traced to known bugs in the pinned UI library versions (Compose 1.7.2 had a
  batch of released TextField-focus/IME fixes after it; Navigation 2.8.2 had
  saved-state restore crashes). Appora now ships Compose 1.7.6, Navigation 2.8.5,
  Activity 1.9.3 and Lifecycle 2.8.7. Every search path is additionally guarded:
  the engine leg is capped and falls back to Apple's public catalog, and no
  search result ever reaches a keyed list without being de-duplicated.
- **A crash journal (flight recorder).** If anything ever does crash on a real
  device, the stack trace is written to `files/crash/` before the process dies
  (last 10 reports, never leaves the device), so the failure can be diagnosed
  from the device instead of guessed at.
- **Apps you already own now show as Acquired automatically.** The purchase
  history — the source of truth for the owned/Acquired state — now syncs from
  Apple by itself: on app start, on sign-in, and on every account switch (when
  missing or older than 6 hours, with an in-flight guard so it never runs
  twice). Search results, the app page and the OWNED filter all follow the
  active account's real library.
- **Downloads work end-to-end and start immediately.** Tapping Download pulls
  Apple's purchase history once if the local table is stale — so an owned app is
  never blocked by a missing history — then enqueues the job instantly. A
  minimal in-app popup ("Download starting · <app>") confirms the tap, the row
  appears in the Downloads → Active tab immediately (QUEUED/RUNNING/PAUSED),
  and the Download button morphs into a live progress pill with Cancel.
- **Release builds are properly signed and updatable.** A permanent release
  keystore (`appora-release.jks`, committed with `keystore.properties`) signs
  every release with full v1+v2+v3 signature coverage, so all future Appora
  updates install cleanly over this one. (The previous 1.5.0 release carried a
  debug key, so Android requires a one-time uninstall before 1.6.0 — see
  KNOWN LIMITATIONS.)
- **Multi-account use is first-class.** Every account keeps its own isolated
  engine state and keychain passphrase; switching is a single instant database
  update with a confirmation popup, and the freshly active account's owned
  state (and history sync) follows the switch automatically.
- **Dark-theme icon visibility fixed app-wide.** The + icon (Accounts),
  share/export icons, sync and clear buttons and every other icon that rendered
  black-on-black in dark theme now use proper theme tints — the app root also
  provides a correct content color for the entire tree, so no icon can ever
  fall back to invisible defaults again.
- **IPA Inspector now reports FairPlay encryption.** The inspector reads the
  Mach-O `LC_ENCRYPTION_INFO(_64)` load command of the main executable and
  shows an **Encrypted** (App Store FairPlay DRM, cryptid) or **Decrypted**
  status chip on the package, with the raw cryptid and the presence of the
  embedded `SC_Info` FairPlay license. Handles thin and fat binaries
  (including big-endian fat headers wrapping little-endian slices) and never
  trusts a corrupt file. Covered by new unit tests.
- **New launcher icon.** A refined modern mark: a bold rounded white delta
  with a cyan download arrow at its heart, over an indigo-to-violet gradient
  with feathered aurora orbs and a soft glow (plus a matching monochrome/
  themed-icon variant). Verified at launcher and small sizes.

---

## What's new in 1.5.0

- **Download is now fully functional end-to-end.** Tapping Download on an owned app
  starts a real queue job with a foreground notification, live byte-level progress
  parsed from the engine, and a Download button that morphs into a progress pill
  with a Cancel control. Finished IPAs land in the **device's public Downloads
  folder**, each app in its own folder named after the app (`Download/<AppName>/`),
  and are registered in the Library automatically. Cancelling stops the engine run,
  deletes partial files, and restores the button.
- **Download never touches purchase history.** The engine now runs without the
  purchase flag: Acquire owns licensing, Download only moves packages. Attempting to
  download an app the account does not own explains the Acquire-first step instead of
  failing silently.
- **Acquire feedback.** A successful acquire is mirrored into the local history
  immediately, so the button flips to a green **Acquired** state at once. The info
  affordance is a minimal inline caption instead of a large centered icon.
- **Choose version no longer stalls.** The version list renders as soon as the ID
  list arrives (seconds), and display metadata fills the rows in progressively.
  Per-version metadata failures are shown on the row, never fatal; metadata
  concurrency is capped at 2 engine processes to avoid Apple rate limits.
- **Crash fixes.** All lists are de-duplicated by track ID before being keyed in
  LazyColumns (the engine reports some apps once per platform; duplicate keys crash
  Compose outright). Search also caps the engine leg at 45 s and falls back to
  Apple's public catalog.
- **Layout fixes.** The Downloads tab labels can no longer crop their counts
  (label + count badge layout), and the purchase-history selection bar uses a
  two-row layout so the Acquire/Download actions always fit, regardless of how many
  items are selected.
- **Purchase history syncs progressively.** Each page is stored as it arrives, so
  the list builds up live with a running count instead of appearing empty for
  minutes.
- **Real download concurrency control.** Settings → Simultaneous downloads is now
  enforced (in-process limiter around the engine), preventing OOM kills and Apple
  rate limiting during batch downloads.
- **New launcher icon.** A bold geometric "A" with a download-arrow crossbar on a
  deep-indigo background with a soft glow.
- **About section.** Branding (Created by Nazim Shah) and a one-tap link to
  naxim-labs.netlify.app in Settings → About.

---

## What's new in 1.2.0

- **Fixed the sign-in "endless loading".** The first sign-in now shows what the engine
  is actually doing instead of a silent spinner. Root cause: on first use the engine
  must prepare its pinned Apple components (~130 MB: AppleMediaServices, commerce,
  CoreFP, CoreFP.icxs) by streaming Apple's macOS restore image from Apple's CDN, which
  legitimately takes minutes. Appora 1.2.0:
  - streams live status from the engine (`APPORA_STATUS sap=...`,
    `APPORA_PROGRESS_SAP read=...`, Unicorn runtime progress) into the sign-in sheet as
    a progress line, so the first login is transparent;
  - moves the component cache from the OS-purgeable `cacheDir` to a persistent
    `filesDir` location (migrated automatically), so Android can never wipe it and
    force a re-download;
  - extends the first-login timeout to 45 minutes only when the components are not
    cached yet, and shows a one-time note about the ~130 MB preparation.
- **66% smaller APK: 66 MB -> 22.5 MB.** R8 shrinking is now enabled for release
  builds (the unused icon sets and libraries are stripped; dex 47 MB -> 3.9 MB) and the
  Go engine stays compressed inside the APK.
- **Smoother, glitch-free navigation.** Tab switching now uses quick 120 ms fades
  instead of the slow 700 ms default cross-fade, the pill bar's layout no longer
  animates (fixed-height, fixed-width slots; only colors change), and the Home tab is
  always reachable from any other tab (it now pops back to the single Home entry
  instead of fighting the saved-state restore).
- **Debug vs release:** install the **release** APK for daily use. The debug build is
  unoptimized and is naturally slower and much larger.

## What's new in 1.1.0

- **Fixed the Android `netlinkrib: permission denied` crash.** On Android 11+,
  `net.Interfaces()` is denied to untrusted apps, which made the engine fail with
  `failed to get mac address: failed to get network interfaces: route ip+net:
  netlinkrib: permission denied`. The engine now resolves its device identity through a
  platform hook: **Android never enumerates network interfaces at all.** A locally
  administered unicast MAC is generated once (12 uppercase hex digits, e.g.
  `A2B2C3D4E5F6`, locally-administered bit set, unicast bit clear) and persisted as
  `machine-id` in the account's engine state directory, alongside the session and auth
  tokens. The identity is reused for every future request, so the device guid is stable
  across sessions and users do not get repeated 2FA prompts. No extra permissions are
  needed and no rooted device is required. See
  [docs/ENGINE_DECISION.md](docs/ENGINE_DECISION.md).
- **Redesigned navigation bar.** The bottom bar is now a floating pill with fully
  rounded left and right edges, anchored statically above the gesture bar. The selected
  destination expands into a filled pill with its label; unselected destinations show
  icon only. Every label is single-line, so the bar can never grow or wrap
  disproportionally.
- **Layout polish.** App cards, status chips, filter pills, selection bars, quick-action
  tiles and section headers are all constrained to single-line text with fixed
  minimum heights, so rows no longer stretch unevenly. List rows use an in-row overflow
  menu instead of an overlapping button.
- **Robustness.** Batch and purchase-history bulk actions now resolve catalog metadata
  with one batched lookup instead of one network call per app; interrupted sign-ins no
  longer leave orphaned engine state directories behind; re-connecting an existing Apple
  ID replaces the old account instead of duplicating it.

---

## Highlights

- **Multiple Apple Accounts** with isolated encrypted sessions, switching, logout, 2FA, and
  account-specific purchase history.
- **Real App Store data.** Search uses the authenticated storefront through the bundled
  engine and enriches results with Apple's public iTunes catalog (icons, developer,
  description, ratings, screenshots).
- **Purchase history** pulled page by page from Apple, with search, platform filters,
  multi-select, acquire, and download.
- **Version browser** with external version IDs, release dates, minimum iOS, latest badge,
  multi-select, and batch download.
- **Acquire licenses** through Apple's legitimate purchase endpoint. Paid apps are never
  bypassed; Appora only reports success when Apple confirms the entitlement.
- **Reliable downloads** driven by WorkManager and a foreground service, with progress,
  pause/resume, retry, cancellation, duplicate prevention, package verification, and
  library registration.
- **Local IPA library** with metadata read from the archive itself (Info.plist, Mach-O
  architectures, embedded provisioning profile), search/sort/filter, import, rename,
  share, export, and delete.
- **IPA Inspector** with a compatibility report for a target iOS version, architecture
  analysis, signing/entitlement details, and a clear disclaimer.
- **Prepared and custom lists**: popular apps, popular apps not owned, purchase history,
  custom lists with import/export, and bulk operations.
- **Device Manager** that detects USB-attached Apple devices through Android's UsbManager
  and explains precisely why installation cannot be done from Android, with sensible
  alternatives.
- **Premium Material 3 UI**: deep navy surfaces, blue/violet accents, Inter typography,
  dark/light/AMOLED themes, dynamic color, animations, and polished empty/loading/error states.

---

## Requirements

| Tool | Version |
| --- | --- |
| Android Studio | Ladybug 2024.1 or newer (or any IDE with AGP 8.5 support) |
| JDK | 17 or newer (tested with Temurin 21) |
| Android SDK | Platform 35, Build-Tools 35.0.0 |
| Android NDK | 27.2.12479018 — only needed if you rebuild the engine |
| Gradle | 8.9 (wrapper included) |
| Device | ARM64, Android 10 (API 29) or newer |

Appora ships the compiled App Store engine in
`app/src/main/jniLibs/arm64-v8a/libappora-engine.so`, so **you do not need the NDK or Go
to build the APK**. The NDK is only required to rebuild the engine from source.

---

## Build

```bash
cd Appora
./gradlew assembleDebug
./gradlew assembleRelease
```

Outputs:

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`

### Release signing

The provided APKs are signed with a debug certificate so they install directly via
sideloading. For your own distribution, generate a release keystore:

1. Copy `keystore.properties.example` to `keystore.properties`.
2. Generate a keystore:

   ```bash
   keytool -genkeypair -v -keystore keystore/appora-release.jks \
     -alias appora -keyalg RSA -keysize 2048 -validity 10000
   ```

3. Fill in `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`.
4. Run `./gradlew assembleRelease`.

If `keystore.properties` is absent, the release build falls back to the debug signing
config so CI and local experiments still work.

### Rebuilding the engine (optional)

The engine is a patched build of [ipatool-termux](https://github.com/d3vin4/ipatool-termux).
The patches add secure stdin password input, an environment-provided keychain passphrase,
machine-readable download progress, storefront logging, version minimum-OS/latest
metadata, and **the Android device-identity fix that removes the net.Interfaces()
dependency and persists a stable generated guid**. See
[docs/ENGINE_DECISION.md](docs/ENGINE_DECISION.md) for the full rationale and
build commands.

---

## Project layout

```
Appora/
├── app/
│   ├── src/main/
│   │   ├── java/com/appora/app/
│   │   │   ├── data/
│   │   │   │   ├── db/          Room entities, DAOs, database
│   │   │   │   ├── engine/      Engine bridge + iTunes catalog API
│   │   │   │   ├── downloads/   WorkManager worker + notification actions
│   │   │   │   ├── plist/       Binary/XML plist, Mach-O, IPA inspector
│   │   │   │   ├── repo/        Repositories (accounts, apps, purchases, ...)
│   │   │   │   └── security/    Android Keystore passphrase vault
│   │   │   ├── di/              Manual dependency container
│   │   │   ├── domain/          Error model
│   │   │   └── ui/              Compose screens, ViewModels, theme, navigation
│   │   ├── jniLibs/arm64-v8a/libappora-engine.so
│   │   └── res/                 Strings, themes, icons, fonts
│   └── src/test/                JVM unit tests
├── docs/                        Architecture, parity, testing, limitations, security
├── keystore/                    Release keystore (do not commit)
└── README.md
```

---

## How the engine is used

Appora does not implement a fake Apple client. It executes a real, patched build of
`ipatool` as a child process:

```
Appora (Kotlin) ──ProcessBuilder──▶ libappora-engine.so ──HTTPS──▶ Apple
      │                                   │
      │  JSON lines on stdout              ├─ keyring file (encrypted with a
      │  progress lines on stderr          │  per-account passphrase)
      └─ stdin: Apple ID password           └─ isolated HOME/XDG state directory
                                             with a persisted machine-id guid
```

- Each Apple Account gets its own `HOME`/`XDG_STATE_HOME`, so sessions never mix.
- The Apple ID password is written to the child's **stdin**, never to argv, logs, or disk.
- The keychain passphrase is generated per account, stored wrapped by the **Android
  Keystore**, and passed to the engine through the environment.
- The device guid is a persisted locally-administered MAC (`machine-id`) inside the
  same state directory — stable across sessions, no netlink access required.
- The engine's stdout is parsed as JSON lines; stderr carries `APPORA_PROGRESS` hints for
  the download UI.
- No credential ever leaves the device except to Apple over TLS.

---

## Testing

```bash
./gradlew testDebugUnitTest
```

The suite covers the binary/XML property-list parsers, Mach-O architecture detection,
IPA inspection and compatibility evaluation, iTunes catalog parsing, and (in the engine
source tree) the machine-identity generator, normalizer, and persistence contract. The
provided release APK is signed and was verified with `apksigner`.

What was **not** tested in the build environment: real Apple ID authentication (no test
account), on-device UI rendering (no emulator/phone), and actual IPA downloads against
Apple. See [docs/TESTING.md](docs/TESTING.md) for the full report.

---

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [Feature parity checklist](docs/FEATURE_PARITY.md)
- [Testing report](docs/TESTING.md)
- [Known limitations](docs/KNOWN_LIMITATIONS.md)
- [Security model](docs/SECURITY.md)
- [Engine decision and build](docs/ENGINE_DECISION.md)
- [Third-party notices](THIRD_PARTY_NOTICES.md)

---

## Attribution and license

Appora's own code is released under the MIT License (see [LICENSE](LICENSE)).

Appora bundles and adapts:

- **ipatool-termux** — MIT — https://github.com/d3vin4/ipatool-termux
- **ipatool** by Majd Alfhaily — MIT — https://github.com/majd/ipatool
- **IPA_Downloader** by kda2495 — MIT — https://github.com/kda2495/IPA_Downloader
- **Unicorn Engine** — GPLv2 — https://www.unicorn-engine.org (used by the engine process)
- **mbedTLS** — Apache-2.0
- **Inter** — SIL OFL 1.1 — https://github.com/rsms/inter
- **AndroidX, Jetpack Compose, Kotlin, OkHttp, Coil, kotlinx.serialization** — Apache-2.0

The engine is a separate executable; its GPL component is confined to that process. The
engine's source and build instructions are provided so the corresponding source can be
reproduced.
