# Architecture

## 1. Overview

Appora is a single-module Android application (`:app`) written in Kotlin with Jetpack
Compose and Material 3. It follows a repository/ViewModel architecture with manual
dependency injection, a Room database, WorkManager for durable downloads, DataStore for
settings, and the Android Keystore for credential protection.

The Apple-specific work is intentionally isolated behind a process boundary: the
bundled `libappora-engine.so` executable is a patched build of `ipatool-termux`, spoken
to over its JSON CLI. The UI never implements Apple protocol details and can be updated
independently of the engine.

```
┌────────────────────────────────────────────────────────────────────┐
│  Compose UI (screens, ViewModels, theme, navigation)               │
├────────────────────────────────────────────────────────────────────┤
│  Repositories (accounts, apps, purchases, downloads, library, ...) │
├──────────────────────────────┬─────────────────────────────────────┤
│  Room DB                     │  DataStore settings                 │
├──────────────────────────────┼─────────────────────────────────────┤
│  Keystore passphrase vault   │  WorkManager + DownloadWorker        │
├──────────────────────────────┴─────────────────────────────────────┤
│  IpatoolEngine (ProcessBuilder + JSON lines)                       │
├────────────────────────────────────────────────────────────────────┤
│  libappora-engine.so  ──HTTPS──▶  Apple App Store / iTunes catalog │
└────────────────────────────────────────────────────────────────────┘
```

## 2. Modules and packages

| Package | Responsibility |
| --- | --- |
| `di/AppContainer` | Constructs the database, engine, vault, settings, and repositories. No DI framework, so wiring is explicit and auditable. |
| `data/db` | Room entities, DAOs, converters, and `ApporaDatabase`. Eleven tables: accounts, apps, purchases, downloads, library, custom lists, list apps, operations, versions, activities, devices. |
| `data/engine` | `IpatoolEngine` (process bridge) and `ItunesApi` (public catalog enrichment). |
| `data/repo` | Account, app, purchase, download, library, list, device, activity, and settings repositories. |
| `data/security` | `KeystorePassphraseStore`: AES-256-GCM wrapping of per-account engine passphrases with a non-exportable Android Keystore key. |
| `ui/ApporaRoot.kt` | Root scaffold plus the floating pill navigation bar (stadium shape, fixed height, single-line labels, selected item expands to show its label). |
| `data/plist` | Binary/XML property-list readers, Mach-O architecture parser, and `IpaInspector`. |
| `data/downloads` | `DownloadWorker` (CoroutineWorker), foreground notification, and notification action receiver. |
| `domain` | `ApporaException` and `ErrorKind` mapping. |
| `ui` | Compose screens and ViewModels, organized by feature; `theme`, `components`, `navigation`. |

## 3. Engine boundary

### Why a sidecar process?

Apple's App Store authentication requires SAP request signing and, for downloads, a
kbsync ticket. The reliable open-source implementations are large native codebases.
Running the engine as a separate process gives Appora:

- a stable, already-tested Apple protocol implementation;
- isolation of GPL and native dependencies from the Android UI;
- independent upgrade of the engine without touching the Kotlin code;
- simple JSON-line observability.

The executable is packaged as `jniLibs/arm64-v8a/libappora-engine.so` (a PIE executable)
and executed from `applicationInfo.nativeLibraryDir`, which Android allows even with
scoped storage. `extractNativeLibs="true"` and `useLegacyPackaging = true` keep it
extracted and executable.

### Protocol

Every invocation uses:

```
libappora-engine.so --format json --non-interactive <command> [flags]
```

Environment:

| Variable | Value |
| --- | --- |
| `HOME` | `filesDir/engine/accounts/<accountId>` |
| `XDG_STATE_HOME` | `<HOME>/state` |
| `XDG_CACHE_HOME` | `cacheDir/engine` (shared asset cache) |
| `XDG_DATA_HOME` | `<HOME>/data` |
| `IPATOOL_KEYCHAIN_PASSPHRASE` | per-account random passphrase |
| `IPATOOL_PROGRESS` | `1` (emits `APPORA_PROGRESS` on stderr) |
| `HTTPS_PROXY` / `HTTP_PROXY` | optional user proxy |

The Apple ID password is written to **stdin** using the patched `--password-stdin` flag.
It never appears in argv, logs, or persistent storage.

### Commands used

| Command | Purpose |
| --- | --- |
| `auth info` | Verify a session and read name/email/storefront. |
| `auth login -e … --password-stdin [--auth-code …]` | Sign in; the second call supplies the 2FA code. |
| `auth revoke` | Revoke and delete the account session. |
| `search <term> -l <n>` | Authenticated storefront search. |
| `purchase -i <id>` | Acquire a license (free or already-owned). |
| `list-purchases -l <n> -p <page>` | Purchase history pages. |
| `list-versions -i <id>` | External version identifiers + latest ID. |
| `get-version-metadata -i <id> --external-version-id <vid>` | Version, release date, minimum iOS. |
| `download -i <id> -o <path> [--external-version-id <vid>]` | Download an IPA. |

### Two-factor authentication

The non-interactive CLI returns a "2FA code is required" message when Apple demands a
code. Appora detects it, keeps the account state directory and passphrase, asks the user
for the code, and runs `auth login` again with `--auth-code`. The password is retained only
in the ViewModel memory for the duration of the flow.

## 4. Data model

- **AccountEntity** — email, display name, storefront, active flag, status, color.
  The password and passphrase are never stored in Room.
- **AppEntity** — rich catalog metadata from iTunes, merged with engine search results.
- **PurchaseEntity** — Apple-confirmed ownership per account (`accountId + trackId`).
- **DownloadEntity** — durable queue row (status, bytes, file path, error, attempts).
- **LibraryEntity** — local IPA metadata read from the archive (bundle, version, min OS,
  architectures, device families, SHA-256, verified flag).
- **CustomListEntity / CustomListAppEntity** — user lists and membership.
- **OperationEntity** — per-app results of a batch run.
- **VersionEntity** — cached version metadata per app.
- **ActivityEntity** — recent activity feed.
- **DeviceEntity** — last USB scan results.

Room uses `fallbackToDestructiveMigration()` during development; a production release
should add explicit migrations.

## 5. Download pipeline

1. `DownloadRepository.enqueue` inserts a `QUEUED` row and schedules a unique
   `OneTimeWorkRequest` (`download-<id>`).
2. `DownloadWorker` loads the row, account, and passphrase; checks metered-network policy
   and free storage; marks the row `RUNNING`; and calls `IpatoolEngine.download`.
3. The engine writes the IPA to `filesDir/downloads/<App>_<version>_<id>.ipa`. A poller
   reads the file size every 500 ms; the engine also emits a total-size hint on stderr.
   Progress is written to Room and to the foreground notification.
4. On completion, `DownloadWorker` optionally verifies the archive (CRC + Info.plist),
   registers the file in the library, computes SHA-256, marks the row `COMPLETED`, and
   logs activity.
5. Failures are classified (`NETWORK`, `STORAGE`, `CORRUPT`, `AUTH`, ...). Transient network
   failures retry up to three times with WorkManager backoff; others fail immediately.
6. Pause/resume/cancel are handled by unique work names and a notification action
   receiver. Partial files are kept so the engine's HTTP range resume can continue.

The row is the source of truth: if the process is killed, WorkManager reschedules the row
and the UI restores the queue on the next launch.

## 6. IPA inspection pipeline

`IpaInspector` never executes package code:

1. Open the zip; find `Payload/<App>.app/Info.plist`.
2. Detect `bplist00` and parse with the dependency-free binary plist reader, or parse XML
   with the JDK DOM parser.
3. Read `CFBundleExecutable`; locate the Mach-O binary inside the `.app`; parse thin/fat
   headers for CPU architectures.
4. Extract the embedded `embedded.mobileprovision` plist from the CMS blob; read team,
   application identifier, `get-task-allow`, beta flags, and device count.
5. Evaluate a compatibility report for a user-supplied target iOS version:
   minimum OS, architecture, and provisioning presence. The report explicitly states that
   static compatibility is not a guarantee Apple will accept the install.
6. Optionally verify every zip entry's CRC.

## 7. Security boundaries

| Asset | Protection |
| --- | --- |
| Apple ID password | stdin pipe only; never argv, disk, or logs. |
| Engine keychain passphrase | Random 32 bytes per account; AES-256-GCM in Android Keystore; stored ciphertext in private SharedPreferences. |
| Apple session file | Encrypted by the engine with the per-account passphrase; isolated per-account HOME/XDG directory. |
| Account state | Deleted on logout/sign-out. |
| Network | TLS via the engine's Go HTTP client and OkHttp; no credential-bearing request to any third party. |
| Logging | Timber debug tree only in debug builds; engine stdout/stderr reduced to structured results; secrets never logged. |
| Backup | `allowBackup=false`; data extraction rules exclude shared prefs, files, and database. |

See [SECURITY.md](SECURITY.md) for the full model.

## 8. Threading

- ViewModels use `viewModelScope` and `StateFlow` with `SharingStarted.WhileSubscribed(5000)`.
- Repositories perform blocking I/O on `Dispatchers.IO`.
- Engine processes run on `Dispatchers.IO`; stdout/stderr are drained concurrently and
  joined before returning.
- WorkManager workers are `CoroutineWorker`s; the engine call is wrapped in a
  `coroutineScope` with a progress poller and a cancellation watchdog that destroys the
  child process when the worker is stopped.

## 9. Build configuration

- `compileSdk 35`, `minSdk 29`, `targetSdk 35`, ARM64 only.
- Kotlin 2.0.21, AGP 8.5.2, Compose BOM 2024.09.03, Room 2.6.1, WorkManager 2.9.1.
- `useLegacyPackaging = true` so the engine is extracted and executable.
- Release signing reads `keystore.properties`; absent, it falls back to debug signing.
- R8 minification is disabled in the provided release because the build sandbox has a
  4 GB memory limit and R8 was OOM-killed. Enable it for production by setting
  `isMinifyEnabled = true` and `isShrinkResources = true` in `app/build.gradle.kts`.
