# Appora

**Appora** is a native Android App Store companion built on top of the open-source
[ipatool](https://github.com/majd/ipatool) ecosystem. It turns the command-line
[IPA_Downloader](https://github.com/kda2495/IPA_Downloader) workflow into a complete,
premium Android application: authenticated search, Apple Account management with 2FA,
purchase history, version browsing, bulk acquisition and downloads, a local IPA library,
package inspection, and honest device-compatibility reporting.

Appora is an independent client and is not affiliated with Apple. Apple, App Store,
iPhone, and iPad are trademarks of Apple Inc.

**Current version: 1.4.0**

---

## What's new in 1.4.0

- **Acquire finally works.** In 1.3.0 every authenticated engine call that streamed a
  progress line to stderr (`APPORA_STATUS sap=cached`) was misread as an engine error,
  which is exactly the "App Store engine error: APPORA_STATUS sap=cached" red banner on
  the Acquire button. The engine's real success/failure contract is JSON on stdout; 1.4.0
  reads it correctly, treats `APPORA_*` status lines as the progress chatter they are,
  and only falls back to stderr text (with the chatter stripped) when the engine produced
  no JSON at all.
- **Purchase history no longer loads forever.** The screen started in a `syncing` state
  that its own guard prevented from ever being resolved, so the progress bar spun
  forever. The state machine and the auto-sync are fixed, and the page loop now also
  stops when a page adds nothing new.
- **The Download button does something.** Downloading an app you do not own yet now
  acquires the free license first (exactly like the Acquire button) and then queues the
  IPA; a paid app you do not own is refused with a clear explanation instead of failing
  silently.
- **Batch tools by app IDs.** New "App IDs" source in the Batch screen: paste a list of
  App Store IDs (comma, space or newline separated) and batch-acquire them into your
  purchase history or batch-download them as IPAs. Append `appID:versionID` to pin an
  exact version for download.
- **Acquire explains itself.** An (i) icon next to the Acquire button explains that
  acquiring adds a license to the Apple Account's purchase history, which then lets any
  older iOS device signed in with the same account download the app.
- **Edge cases are honest.** Already-owned apps are reported as "Already in your purchase
  history" instead of looking like a failure; paid apps are reported as not acquirable
  from here (buy on an Apple device, then download); per-app batch results show
  acquired / already-owned / failed counts.
- **Account management in Settings.** The gear icon's Settings screen now has a full
  Accounts section: current account card, switch account, remove account, and add/manage
  accounts.
- **Search is crash-proof.** The engine path is fully shielded (any engine failure falls
  back to Apple's public catalog), and every coroutine carries a terminal catch so no
  engine or storage error can crash the app.
- **19/19 unit tests pass**, including new tests that lock in the engine output contract
  using real captured engine output as fixtures.

## What's new in 1.3.0

- **Sign-in actually completes now.** The store emulator inside the engine had a fatal
  gap: when Apple answers a sign-in attempt with a server dialog (which happens for
  **every** 2FA-enabled account on the first attempt, and for wrong passwords), the
  emulated Apple framework reached for the `AMSError` factory, which was not
  implemented, so the guest aborted and the sign-in hung forever. Appora 1.3.0 syncs
  the engine with the current upstream ipatool fixes (same pinned macOS 27.0.1 / 26A434
  profile):
  - `AMSError` is now implemented as an `NSError` factory, so Apple's dialog replies
    (2FA challenge, wrong password, account notices) complete with a real, structured
    message instead of a hang;
  - unknown class objects no longer crash string formatting;
  - the SAP component bundle moves to the leaner v5 set (7 pinned files, roughly 80 MB
    of CDN reads instead of about 240 MB, including the FairPlay runtime files);
  - sign-in status lines (`APPORA_STATUS`, `APPORA_PROGRESS_*`) are preserved and keep
    streaming into the account sheet.
  The whole chain was re-verified end to end in a live test against Apple's servers:
  after the one-time component preparation, a sign-in attempt returns Apple's real
  answer (for example a clean "This Apple Account has been disabled…" for a fake
  account) in seconds.
- **Truly floating navigation bar.** The pill now overlays the content: screens scroll
  edge-to-edge underneath it instead of ending on a solid scaffold strip behind the
  bar. The pill keeps fixed-height, fixed-width slots, so tab switching never reflows
  or glitches.
- **Four tabs, more room.** Settings moved out of the bar (it is on the Home screen via
  the account hero gear); the bar keeps the four core destinations: Home, Search,
  Library, Downloads.
- **Snappier tabs.** Navigation fades were cut to 90/60 ms (from the 700 ms default),
  and every screen now handles system-bar insets properly (nothing draws under the
  status bar; the last list row is never hidden behind the pill or the gesture bar).
- **Batch operations confirmed.** Multi-select from purchase history, lists, popular
  apps, or search, then **batch-acquire** (adds licenses to the Apple account, the
  same thing IPA_Downloader's bulk purchase does) or **batch-download** (queues every
  selection into the serial WorkManager download queue, auto-acquiring licenses
  first), with pause/cancel/retry.

## What's new in 1.2.0

- **Fixed the sign-in "endless loading" feedback.** The first sign-in shows what the
  engine is doing instead of a silent spinner (live status stream, persistent
  component cache, 45-minute timeout while the one-time component preparation runs).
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
