# Engine Decision

## 1. Requirements

Appora needs a backend that can, on an Android ARM64 device:

1. Authenticate an Apple Account, including 2FA.
2. Search the authenticated storefront.
3. Acquire a license (free or already-owned).
4. List purchase history.
5. List external version IDs and version metadata (including minimum iOS).
6. Download the latest or a specific version by external version ID.
7. Run without downloading multi-gigabyte Apple images.
8. Resolve a **stable device guid** on Android, where `net.Interfaces()` is denied.
9. Be maintainable and legally distributable.

## 2. Candidates investigated

### A. `ipatool-cpp` (Sorvigolova/ipatool, used by the original project)

- C++20 port of ipatool, embedded in IPA_Downloader as `ipatool-cpp-1.3.5-*`.
- Uses libcurl, mbedTLS, nlohmann-json, minizip, and Unicorn Engine.
- Runs Apple's FairPlay/SAP dylibs in a **Unicorn x86-64 sandbox** with assets embedded at
  build time (no 2.4 GB image download).
- Feature-complete for the original workflow: `auth`, `search`, `purchase`,
  `list-purchases`, `list-versions`, `get-version-metadata`, `download
  --external-version-id`.
- No Android build is published. Cross-compiling curl + mbedTLS + Unicorn + minizip for
  Android ARM64 is possible but substantial, and the x86-64 guest emulation on an ARM64
  host is slower than a native implementation.

### B. Upstream Go `ipatool` (majd/ipatool)

- Modern Go implementation with `list-versions`, `get-version-metadata`, external version
  downloads, and `list-purchases`.
- Current releases use a Unicorn-based SAP signer that downloads a **2.4 GB macOS 27 IPSW**
  and extracts ~120 MB of Apple frameworks before signing. The Android build tags do not
  cover `GOOS=android` for the Unicorn library loader, and the desktop Unicorn runtime is
  not available on Android.
- Not viable on a phone without porting Unicorn and accepting a multi-gigabyte first-run
  download.

### C. `ipatool-termux` (d3vin4/ipatool-termux)

- Android/Termux port based on the `feature/fairplay-upstream-framework` branch.
- Replaces the Unicorn-based store emulation with a **portable pure-Go store emulator**
  and adds a self-contained FairPlay pipeline.
- Includes Android-specific fixes: Bionic-compatible Unicorn patching, stable device
  identity when Android hides MAC addresses, `renameat2` instead of hard links, and the
  file keyring backend.
- Supports all required commands, including `list-versions`, `get-version-metadata`,
  `download --external-version-id`, `purchase`, and paginated `list-purchases`.
- MIT licensed; the Unicorn runtime is GPLv2 and remains a separate downloaded library.

## 3. Decision

**Use `ipatool-termux`, compiled from source as an Android ARM64 PIE executable.**

Rationale:

- It is the only candidate that runs the full workflow on Android without a multi-gigabyte
  first-run image.
- It preserves the original project's feature set (versions, metadata, external downloads,
  purchase history).
- It is MIT licensed and actively maintained for Android/Termux.
- The engine runs as a separate process, so the GPL Unicorn component stays outside the
  Apache-2.0/MIT app process.

## 4. The Android device-identity (netlinkrib) fix

### The problem

On Android 11+, untrusted applications are denied the netlink socket that
`net.Interfaces()` needs. Upstream, `machine.MacAddress()` called `net.Interfaces()`
first and failed hard:

```
failed to get mac address: failed to get network interfaces:
route ip+net: netlinkrib: permission denied
```

The Termux port had a persisted fallback, but it lived *behind* the interface
enumeration, so the permission error aborted the whole command before the fallback
could run. Even where enumeration succeeds, the kernel reports the dummy address
`02:00:00:00:00:00` for every interface, which is unusable as an identity.

### The fix

The lookup is restructured as a platform hook:

- `machine.go` no longer enumerates interfaces itself. `MacAddress()` delegates to
  `m.resolveMacAddress()`, which each platform owns.
- `mac_address_select.go` (`//go:build !android`) keeps the upstream behavior: enumerate
  interfaces, pick the best usable hardware address.
- `mac_address_android.go` (`//go:build android`) **never calls `net.Interfaces()`**. It
  returns `persistedMacAddress()`:
  1. Read `<state>/machine-id` (the same directory that holds the encrypted session and
     auth tokens, i.e. `XDG_STATE_HOME/ipatool` or `$HOME/.ipatool`).
  2. If missing or corrupt, generate a fresh identity and persist it with `0o600`.
  3. Return the identity.
- `machine_identity.go` (no build tag, unit-tested on the host) provides:
  - `generateMachineID()` — 6 random bytes with bit 0 clear (unicast) and bit 1 set
    (locally administered), rendered as **12 uppercase hex digits without separators**,
    e.g. `A2B2C3D4E5F6`;
  - `normalizeMachineID()` — accepts the compact form and the `a2:b2:c3:d4:e5:f6`,
    `A2-B2-...`, and `a2b2.c3d4.e5f6` forms, validating unicast and non-dummy rules;
  - `formatMachineID()` — renders hardware bytes back into the compact uppercase form.
- `pkg/appstore/machine_id.go`'s `machineIdentity()` now accepts both the separated
  hardware-address forms and the compact 12-hex-digit form, so the persisted guid flows
  into the guid sent to Apple (`strings.ToUpper(hex.EncodeToString(...))` — also 12
  uppercase hex digits) without any parsing friction.

### Why this meets every requirement

1. **No netlink dependency:** Android never enumerates interfaces; the
   `netlinkrib: permission denied` path is unreachable.
2. **Valid format:** 12-character uppercase hex, locally-administered unicast MAC,
   verified by `TestGenerateMachineIDIsCompactUppercaseHex` and
   `TestNormalizeMachineIDAcceptsSeparatedForms`.
3. **Persistence:** the guid is written to the account's engine state directory, next to
   the session/auth tokens, on first launch and reused thereafter — so Apple sees the same
   device every time and users do not get repeated 2FA prompts.
4. **No permissions, no root:** plain file I/O inside the app's private storage.
5. **Compiles cleanly for Android:** the patched tree passes
   `go vet`/`go build`/`go test` on the host, `GOOS=android GOARCH=arm64` vet, and the
   android-tagged test binary compiles with `go test -c` against the NDK 27c toolchain
   with `CGO_ENABLED=1`.

The stale `machine-id` from interrupted sign-ins is cleaned up by Appora:
`AccountRepository.pruneOrphanStateDirs()` removes state directories (session, tokens,
and machine identity) that no longer belong to a saved account.

## 4b. The sign-in SAP component bootstrap (why the first login takes minutes)

On first use the engine must prepare the pinned Apple frameworks its pure-Go store
emulation needs (`AppleMediaServices`, `commerce`, `CoreFP`, `CoreFP.icxs`; ~130 MB
in total). There is no smaller official source: upstream extracts them from a macOS
restore IPSW, and so does this port — by streaming
`https://updates.cdn-apple.com/.../UniversalMac_27.0.1_26A434_Restore.ipsw` through
HTTP **range requests** (an AEA-decrypting APFS reader pulls only the needed regions).
That is a long network operation that previously ran completely silently, which users
experienced as an endless sign-in spinner.

Appora's engine patches make the bootstrap observable and cheap to repeat:

- `internal/sap/assets/assets.go` emits `APPORA_STATUS sap=cached|bootstrap` on stderr
  (`IPATOOL_PROGRESS=1`), so the host knows whether login will be instant or will
  bootstrap.
- `internal/sap/assets/http_range.go` counts every remote byte read and emits a
  throttled `APPORA_PROGRESS_SAP read=<cumulative>` line (every 4 MiB).
- `internal/sap/unicorn/cache.go` + `appora_progress.go` do the same for the
  one-time GPL Unicorn runtime download (`APPORA_STATUS unicorn=bootstrap`,
  `APPORA_PROGRESS_UNICORN total=… offset=…`).

The app side maps those lines to human status text in the sign-in sheet, raises the
login timeout to 45 minutes only while the components are missing, and keeps the
component cache in `filesDir/engine/cache` (never the OS-purgeable `cacheDir`), so the
bootstrap runs at most once per install.

## 5. Other patches applied by Appora

| File | Patch | Why |
| --- | --- | --- |
| `cmd/auth.go` | Add `--password-stdin`; read the password from stdin | Never put the Apple ID password in argv. |
| `cmd/common.go` | Fall back to `IPATOOL_KEYCHAIN_PASSPHRASE` | Passphrase via environment, not argv. |
| `cmd/auth.go` | Log `storefront` on login and `auth info` | Account UI and catalog country. |
| `pkg/appstore/appstore_download.go` | Emit `APPORA_PROGRESS total=… offset=…` on stderr | Real download percentage. |
| `cmd/list_versions.go` | Log `latestExternalVersionID` | Mark the latest build. |
| `pkg/appstore/appstore_partial_zip.go` | Parse `MinimumOSVersion` from Info.plist | Version browser minimum OS. |
| `pkg/appstore/appstore_get_version_metadata.go` | Expose `MinimumOSVersion` | Same. |
| `cmd/get_version_metadata.go` | Log `minimumOSVersion` | Same. |
| `pkg/util/machine/*` | Platform-specific identity resolution + persisted compact guid | The netlinkrib fix. |

No Apple protocol behavior is changed. No authentication is simulated. No payment is
bypassed.

## 6. Build

Prerequisites: Go 1.26+ (tested 1.27.4), Android NDK 27c, `CGO_ENABLED=1`.

```bash
export ANDROID_NDK_HOME=$ANDROID_SDK/ndk/27.2.12479018
export TOOLCHAIN=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin
export CC=$TOOLCHAIN/aarch64-linux-android29-clang
export CXX=$TOOLCHAIN/aarch64-linux-android29-clang++
export CGO_ENABLED=1 GOOS=android GOARCH=arm64

go build -trimpath -buildmode=pie \
  -ldflags="-s -w -X github.com/majd/ipatool/v2/cmd.version=appora-1.0.0" \
  -o app/src/main/jniLibs/arm64-v8a/libappora-engine.so .
```

Tests (host) and Android cross-check:

```bash
go generate ./pkg/... ./cmd/...
go test ./... -count=1                      # host suite
GOOS=android GOARCH=arm64 go vet ./pkg/util/machine/
GOOS=android GOARCH=arm64 go test -c ./pkg/util/machine/ -o /tmp/machine-test
```

The resulting file is a PIE executable linked only against `libc.so` and `libdl.so`, with
`interpreter /system/bin/linker64`, for Android 29+. It is named `libappora-engine.so` so
AGP packages it in `jniLibs/arm64-v8a` and the installer extracts it to
`nativeLibraryDir`, from where Android permits execution.

## 7. Why not JNI / c-shared?

A `c-shared` JNI wrapper would require reworking the CLI's global state and cobra command
handling, and would make a crash in the engine take down the app process. A sidecar
process:

- isolates crashes and memory;
- keeps the GPL component outside the app process;
- allows the engine to be replaced independently;
- gives a simple, observable JSON protocol;
- works with the existing, tested CLI.

The cost is process-spawn latency (tens of milliseconds) and a larger APK, which is
acceptable for this workload.

## 8. Licensing

- `ipatool-termux` and upstream `ipatool`: MIT.
- Unicorn Engine: GPLv2, downloaded at runtime by the engine (not linked into the app).
- Appora's Kotlin code: MIT.
- Distributors must satisfy GPLv2 for the Unicorn component (source offer / notices). The
  engine source and build instructions are provided in this repository.
