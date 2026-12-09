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

## First public release

The first public Appora release packages the current stable Android client for downloading iOS apps as IPA files, managing App Store purchase history, inspecting IPA metadata, and running batch operations. It is distributed as a signed arm64 release APK for Android 10 and newer.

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

The published v1.0.0 APK is a signed arm64 release build for Android 10 and newer. The private release keystore is intentionally excluded from this public repository. For a separate distribution build, generate your own release keystore:

1. Copy `keystore.properties.example` to `keystore.properties`.
2. Generate a keystore:

   ```bash
   keytool -genkeypair -v -keystore keystore/appora-release.jks \
     -alias appora -keyalg RSA -keysize 2048 -validity 10000
   ```

3. Fill in `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`.
4. Run `./gradlew assembleRelease`.

If `keystore.properties` is absent, the release build uses the debug signing configuration for local development.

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
