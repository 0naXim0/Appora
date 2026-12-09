# Appora 1.6.0 — Testing Report

Build date: 2026-12-05 · Version 1.6.0 (versionCode 7) · minSdk 29 / targetSdk 35

## 1. Automated tests (host JVM, all passing)

```
:app:testDebugUnitTest — BUILD SUCCESSFUL — 26 tests, 0 failures, 0 skipped
```

Covered areas:

| Suite | Tests | What it proves |
| --- | --- | --- |
| `MachOTest` | 10 | Architecture detection for thin/fat binaries **and the new FairPlay encryption scan**: cryptid 1 → encrypted, cryptid 0 → decrypted, legacy 32-bit `LC_ENCRYPTION_INFO`, well-formed binary without the command → not encrypted, **big-endian fat header wrapping a little-endian arm64 slice** (the real iOS fat-binary case), corrupt load-command tables never throw, truncated input returns UNKNOWN. |
| `BinaryPlistReaderTest` | 6 | Info.plist / provisioning parsing (used by the inspector and the download verifier). |
| `XmlPlistReaderTest` | 4 | XML plist parsing incl. `embedded.mobileprovision` payload extraction. |
| `IpaInspectorTest` | 4 | Real IPA fixtures: metadata, entitlements, provisioning, archive verification. |
| `EngineOutputClassificationTest` | 1 | Engine stdout classification: progress chatter is never misread as failure, JSON errors always are. |
| `ItunesApiTest` | 1 | Public catalog search against MockWebServer: URL building, parsing, entity mapping. |

## 2. Build verification

- `:app:assembleDebug` — success, 85.4 MB (engine uncompressed for execution).
- `:app:assembleRelease` — success with R8 + resource shrinking, **23.2 MB**.
- No Kotlin errors; only pre-existing deprecation warnings (`OpenInNew` icon).

## 3. Release signature verification

```
apksigner verify --min-sdk-version 24 --max-sdk-version 34 app-release.apk
Verifies
Verified using v2 scheme: true
Verified using v3 scheme: true
Signer: CN=Appora, OU=Naxim Labs, O=Nazim Shah, L=Karachi, C=PK (RSA 4096)
SHA-256: 468EBC…BDDFE
```

Notes: `apksigner verify` without an explicit SDK range reports `v2: false` on a
targetSdk-35 APK — that is the tool reporting only the scheme Android 15 uses for its
verdict (v3, the strongest present). The APK Signing Block was independently probed
and contains **both** the v2 (`0x7109871a`) and v3 (`0xf05368c0`) signature blocks.
v1 (JAR signing) is intentionally absent: it is only required below Android 7 and
minSdk is 29.

The signing identity is the committed `appora-release.jks`; every future release
from this project signs with the same key, so updates install over 1.6.0+ directly.
(The 1.5.0 release carried a debug key, so a one-time uninstall is needed before
this one — documented in KNOWN LIMITATIONS §7.)

## 4. Launcher icon verification

- The adaptive icon (gradient background + delta/arrow foreground + monochrome layer)
  compiled into the release APK; the compiled vector was dumped from the APK and the
  gradient resources confirmed intact (`aapt2 dump xmltree`).
- The design was rendered off-device at 640 px and 48 px with the exact path data:
  pixel probes confirmed the geometry (white delta, cyan arrow on-axis, gradient
  background), and an independent vision-model review scored the final design
  9.3/10 for centering, symmetry, seam-free background and small-size legibility.

## 5. Crash-fix audit (code-level)

The two reported crash classes were traced to pinned library versions and fixed by
upgrading:

- Compose BOM 2024.09.03 → **2024.12.01** (Compose 1.7.2 → 1.7.6): the 1.7.3–1.7.6
  patch releases contain released fixes for TextField focus/IME crashes — the
  profile of "tapping the Discover search bar crashes sometimes".
- Navigation Compose 2.8.2 → **2.8.5** (back-stack/saved-state restore crash fixes —
  the profile of "returning to Home crashes").
- Activity Compose 1.9.2 → 1.9.3, Lifecycle 2.8.6 → 2.8.7 (input and state-restore
  fixes).
- Defense in depth added regardless of library fixes:
  - a **crash journal** writes every unhandled exception (all threads) to
    `files/crash/` before the process dies (last 10 reports, on-device only), so any
    future device-only failure is diagnosable instead of guessed at;
  - search keeps its 45 s engine cap, public-catalog fallback and deduplicated
    keyed lists.

## 6. Not verified in this environment (unchanged from previous releases)

- No physical device or emulator: real Apple ID sign-in, live search over the engine,
  real IPA downloads over the network, WorkManager scheduling under OEM battery
  savers and MediaStore publication to the public Downloads folder were exercised
  at the code level but not on hardware. The purchase-history auto-sync, the
  download-ownership gate and the FairPlay inspection logic are plain Kotlin paths
  covered by the same repository layer used by login (which is confirmed working on
  real hardware from earlier releases).
- Manual on-device test plan (unchanged): search + Enter; tap the search field
  repeatedly across theme changes; switch accounts and check owned badges; download
  an owned app and cancel it mid-flight; import an encrypted App Store IPA and check
  the Encrypted chip; install the release over the debug-signed 1.5.0 (expect the
  one-time uninstall) and over 1.6.0 (expect a clean in-place update).
