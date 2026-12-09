# Known Limitations

Appora is honest about what it can and cannot do. Nothing in the UI pretends an
unsupported operation succeeded.

## One-time component bootstrap on first sign-in

The first sign-in prepares the engine's pinned Apple components (the v5 bundle, seven
files, roughly 80 MB of CDN reads from Apple's macOS restore image) over the network.
On a slow connection this can take several minutes; the sign-in sheet shows live
progress and the operation runs at most once per install (the components are cached
persistently and survive app restarts). Upgrades from 1.2.x re-run the bootstrap once
because the pinned bundle changed (v4 -> v5).

## 1. The Android device guid is generated, not the hardware MAC

Android denies `net.Interfaces()` to apps (`netlinkrib: permission denied`) and reports a
dummy `02:00:00:00:00:00` address anyway, so the engine uses a generated
locally-administered unicast guid (`machine-id`, 12 uppercase hex digits) persisted per
account. Consequences: each connected Apple Account appears as its own stable "device";
Apple sees a locally-administered MAC rather than a burned-in one. Both are normal for
this class of client and do not affect authentication.

## 2. iOS installation is not possible from Android

**What is missing:** `usbmuxd`, `lockdownd`, `installation_proxy`, TLS pairing records,
and `libimobiledevice`. A normal Android app cannot provide these. Android's `UsbManager`
can detect an Apple device and grant USB permission, but it cannot run Apple's USB
multiplexing daemon or store a trusted pairing record in a privileged location.

**What Appora does instead:** detects USB-attached Apple devices (vendor 0x05AC), shows
vendor/product/serial, explains the limitation, and offers export/share so the IPA can be
installed with AltStore, Sideloadly, or `ideviceinstaller` on a computer. There is no fake
install button and no simulated progress.

**Consequence:** connected-device app inventory and offloaded-app lists are also
unsupported, because both require pairing with the device.

## 3. Paid apps

Appora never bypasses payment. The engine calls Apple's legitimate `buyProduct` endpoint
through `purchase -i`. If the account does not already own a paid app, Apple rejects the
transaction. Appora shows the rejection and advises completing the purchase on an Apple
device. Only a confirmation from Apple is reported as success.

## 4. Two-factor authentication

Appora uses a two-step non-interactive login:

1. `auth login --password-stdin` without a code.
2. If Apple demands a code, Appora asks the user and runs `auth login` again with
   `--auth-code`.

If Apple rejects the second attempt (for example, because the SRP session expired), the
user must restart sign-in. The password is held only in the ViewModel memory during the
flow. No 2FA code is stored or logged.

## 5. First-download engine assets

The Termux port downloads the Unicorn runtime and Apple FairPlay assets on first use and
patches the Unicorn library for Bionic. This requires network access and temporary
storage, and the first download can take longer than subsequent ones. The engine caches
the assets under the app's cache directory; "Clear engine cache" in Settings removes them
without deleting account sessions.

## 6. Storefront information

Appora displays the storefront returned by `auth info`/`auth login`. If Apple omits the
field or the session is stale, the UI shows "Unknown". Appora does not infer a storefront
from the device locale.

## 7. Release signing and updates

Release builds are signed with the committed Appora release keystore
(`appora-release.jks`, RSA 4096) using APK Signature Schemes v2 + v3, which covers
every Android version Appora supports (10 through 15+). The keystore ships with the
project (`keystore.properties`), so **every future Appora release is signed with the
same identity and installs cleanly over the previous one**.

Note for upgraders from the 1.5.0 release: that build was signed with a debug key, so
Android requires a one-time uninstall of it before the 1.6.0 (properly signed) release
installs. From 1.6.0 onward, updates install directly over 1.6.0+ without uninstalling.

R8 shrinking and resource shrinking are enabled for release builds (~23 MB APK).

## 8. APK size and ABI

- The APK is ~66 MB because the App Store engine (42 MB) is embedded uncompressed so it
  can be executed from `nativeLibraryDir`.
- Only `arm64-v8a` is shipped. x86_64 emulators without ARM translation cannot run the
  engine; the app shows an "engine incompatible" diagnostic.
- Minimum Android version is 10 (API 29), matching the engine's Bionic build.

## 9. Search pagination

Authenticated search returns a bounded result set (default 30). The public iTunes Search
API is used as a fallback and for enrichment. There is no infinite-scroll search cursor;
the popular list is paginated in pages of 100.

## 10. Resume behavior

The engine resumes partial downloads using HTTP range requests. If Apple invalidates the
partial file or the account's license changes, a retry may restart from zero. Appora keeps
the partial file on pause/cancel so a resume can reuse it.

## 11. WorkManager and OEM restrictions

Downloads run in a WorkManager `CoroutineWorker` with a foreground notification. Some OEM
battery savers kill foreground services or defer WorkManager jobs. Users may need to
exempt Appora from battery optimization. Appora never claims a download completed unless
the file exists and passes verification.

## 12. Missing convenience features

- No in-app update checker. Update the APK manually.
- No manual language selector. Appora follows the Android system language.
- No engine `--debug` toggle. Timber debug logs are available in debug builds only.
- No `--force` purchase for delisted apps (the Go engine build does not expose the C++
  engine's force flag).
- No tablet-specific two-pane layout; Compose adapts to screen width but is not optimized
  for large tablets.
- No Wear OS, Android TV, or Android Auto targets.

## 13. Apple terms and stability

Appora uses the same unofficial App Store endpoints as ipatool. Apple can change or
restrict these endpoints at any time. Authentication may require a fresh 2FA code, and
heavy automated use may trigger rate limits. Appora maps rate-limit errors and never
retries aggressively. Users are responsible for complying with Apple's terms and with the
laws of their jurisdiction.

## 14. No certificate pinning

The engine uses Go's standard TLS stack and Android's system trust store; OkHttp uses the
platform trust store. There is no certificate pinning to Apple's endpoints. A
user-configured proxy is honored and is the user's responsibility.

## 15. Testing gap

No physical device or emulator was available in the build environment. The UI was
compiled and its code paths were reviewed, but not visually verified on a screen. Real
Apple ID authentication and live IPA downloads were not exercised. See
[TESTING.md](TESTING.md) for the full report and the manual test plan.
