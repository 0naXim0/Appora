# Feature-Parity Checklist

Status legend: **Implemented** = working in Appora; **Partial** = working with a
documented difference; **Unsupported** = not possible on Android, with the reason and the
alternative that Appora provides instead.

The source of truth for this checklist is the original `IPA_Downloader.ps1` (v4.6.1),
its `Files/` directory, and the bundled `ipatool-cpp` 1.3.5 CLI.

## A. Apple Account management

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| Add an Apple Account | `AccountRepository.addAccount` → engine `auth login` | Implemented | Password via stdin, never argv. |
| Authenticate | Engine `auth login` | Implemented | Real Apple endpoint; no simulation. |
| Two-factor authentication | Two-step `auth login --auth-code` | Implemented | Appora asks for the code and retries. |
| Handle auth challenges/errors | `ApporaException` mapping + inline errors | Implemented | Invalid credentials, locked account, rate limit, network. |
| Logout | `auth revoke` + state-dir + passphrase deletion | Implemented | Apple session revoked when possible. |
| Switch accounts | `AccountRepository.switchTo` | Implemented | Active account row + isolated state dir. |
| Display current account | Home hero + Accounts screen | Implemented | Name, email, storefront, status. |
| Display storefront | `auth info`/`auth login` log `storefront` | Implemented | Shows "Unknown" if Apple omits it. |
| Account-specific history | Room keyed by `accountId` | Implemented | Fully isolated. |
| Expired sessions | `refresh` marks `NEEDS_AUTH` | Implemented | Re-authenticate from Accounts. |
| Reauthenticate | `refresh` / add-account flow | Implemented | 2FA again when required. |
| Authentication diagnostics | Accounts → diagnostics + Settings engine diagnostics | Implemented | Binary, ABI, version, state dirs, cache. |
| Never store passwords in plaintext | stdin pipe only; no persistence | Implemented | Verified by design and code. |
| Device guid without netlink access | Persisted locally-administered `machine-id` per account | Implemented | Fixes Android 11+ `netlinkrib: permission denied`; stable guid avoids repeated 2FA prompts. |
| Keystore-backed credentials | AES-256-GCM passphrase in Android Keystore | Implemented | Per-account random 32-byte passphrase. |
| No secret logging | Timber debug only; engine output reduced | Implemented | No password/token/cookie logs. |
| No third-party credential transmission | Only Apple endpoints | Implemented | iTunes catalog requests carry no credentials. |

## B. Application search

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| Search by name | Engine search + iTunes enrichment | Implemented | Authenticated storefront first, public catalog fallback. |
| Search by numeric App Store ID | `details(id)` fast path | Implemented | Numeric queries bypass term search. |
| App name | `AppEntity.name` | Implemented | |
| App icon | `AppIcon` (Coil) with monogram fallback | Implemented | Real artwork URL from Apple. |
| Developer name | `AppEntity.developer` | Implemented | |
| Bundle identifier | `AppEntity.bundleId` | Implemented | |
| Description | `AppEntity.description` | Implemented | Expandable. |
| Current version | `AppEntity.version` | Implemented | |
| Supported platform | `AppEntity.platforms` | Implemented | iPhone/iPad/TV/Watch. |
| Minimum iOS | `AppEntity.minOs` | Implemented | From catalog; version browser from IPA metadata. |
| Storefront availability | Search scoped to account storefront; errors mapped | Partial | No per-app storefront matrix; Apple does not expose one. |
| Open app details | `AppDetailScreen` | Implemented | |
| Start acquisition/download | Detail buttons | Implemented | |
| Pagination / load more | Engine limit 30 + "Load more" in popular lists | Partial | Search returns a bounded result set; no infinite scroll. |
| Loading states | Shimmer/spinners | Implemented | |
| Search cancellation | Debounced flow + `flatMapLatest` cancels prior search | Implemented | |
| Empty states | Dedicated empty screens | Implemented | |
| Real data only | No mock search results | Implemented | Fallback is Apple's public catalog, still real. |

## C. Application acquisition / purchase

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| Acquire free apps | Engine `purchase -i` | Implemented | |
| Paid apps | Same endpoint; Apple rejects unpaid purchases | Partial | No payment bypass. Acquire only if already owned; otherwise buy on an Apple device. |
| Never bypass payment/licensing | No bypass code | Implemented | |
| Display acquisition results | Snackbar + activity feed | Implemented | |
| Already owned | `alreadyOwned` flag from engine | Implemented | Apple confirms entitlement. |
| Unavailable/removed apps | Error mapping | Implemented | |
| Storefront restrictions | Error mapping | Implemented | |
| Purchase failures | Inline/snackbar errors | Implemented | |
| Local record of operations | `ActivityEntity` + batch `OperationEntity` | Implemented | Local record is distinct from Apple history. |
| Batch acquisition with per-app results | Batch screen | Implemented | |
| Batch acquire by explicit app ID list | Batch screen → "App IDs" source | Implemented | Current release: paste IDs, per-app results; paid apps that are not owned are reported as blocked. |
| Batch download by explicit app ID list | Batch screen → "App IDs" source | Implemented | Current release: `appID:versionID` pins an exact external version. |
| Force acquire delisted apps (`-f`) | Not exposed | Unsupported | The Go engine build has no `--force` flag; the C++ engine did. |

## D. Apple Account purchase history

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| Fetch account apps | `list-purchases` page by page | Implemented | |
| Icons and names | iTunes enrichment | Implemented | |
| Application IDs | Room `trackId` | Implemented | |
| Acquisition dates | `purchaseDate` | Implemented | Shown when Apple returns it. |
| Search history | Local filter | Implemented | |
| Filter apps | iOS/Mac/TV/Vision | Implemented | |
| Refresh history | Sync button | Implemented | |
| Multi-select | Checkboxes | Implemented | |
| Download selected | Enqueue latest versions | Implemented | |
| Removed apps where Apple permits restore | Downloads use the account's license | Partial | Apple decides availability; Appora reports failures. |
| Separate history per account | `accountId` partitioning | Implemented | |
| Local snapshot vs Apple history | Room snapshot labelled as such | Implemented | Sync replaces the snapshot; no fabricated entries. |
| `--since-year` incremental cache | Replaced by full paginated sync | Partial | Simpler and correct; no year cursor. |

## E. Application version browser

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| Retrieve versions | `list-versions` | Implemented | |
| Version numbers | `get-version-metadata` | Implemented | |
| Version IDs | External IDs shown | Implemented | |
| Release dates | `releaseDate` | Implemented | |
| Identify latest | `latestExternalVersionID` | Implemented | Falls back to first entry. |
| Select older version | Multi-select | Implemented | |
| Select multiple versions | Multi-select | Implemented | |
| Download selected versions | Queue with `--external-version-id` | Implemented | |
| Version errors | Inline error state | Implemented | |
| No invented versions | Only Apple-returned IDs | Implemented | Missing metadata is shown as unresolved, not fabricated. |
| Multi-app version selection | Versions queue from Batch/Lists | Implemented | Select per app, download, continue to next. |

## F. IPA download manager

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| Download latest | Engine `download` | Implemented | |
| Download selected older version | `--external-version-id` | Implemented | |
| Download multiple apps | Queue | Implemented | |
| Queue multiple downloads | Room + WorkManager unique work | Implemented | |
| Progress | File-size poller + total hint + notification | Implemented | |
| Downloaded/total size | Room bytes + engine total | Implemented | Total may be unknown until the engine reports it. |
| Cancel | WorkManager cancel + process destroy | Implemented | |
| Retry | Status reset + reschedule | Implemented | |
| Resume interrupted | Engine HTTP range resume | Partial | Works while Apple keeps the partial file valid. |
| Network interruptions | Classified + WorkManager backoff | Implemented | |
| Prevent duplicates | Active app/version check | Implemented | |
| Verify files | CRC + Info.plist when enabled | Implemented | |
| Insufficient storage | Pre-flight `StatFs` check | Implemented | |
| Survive app restart | Room row + WorkManager reschedule | Implemented | |
| Active/completed/failed views | Tabs | Implemented | |
| Background architecture | WorkManager + foreground service | Implemented | |
| Android storage approach | App storage + FileProvider share + SAF export | Implemented | Engine needs a filesystem path, so SAF trees are not used for the download target. |

## G. Prepared application lists

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| Popular applications list | `assets/AppsList.txt` (730 IDs) | Implemented | Paginated metadata enrichment. |
| Popular not yet acquired | Filter against account purchases | Implemented | |
| Purchase history list | Purchases screen | Implemented | |
| Apps installed on a connected device | Not possible without pairing | Unsupported | See Device Manager. |
| Offloaded apps | Not possible without pairing | Unsupported | See Device Manager. |
| Custom application lists | Lists + ListDetail screens | Implemented | |
| View/search/select lists | Implemented | Implemented | |
| Acquire/download/browse versions | Implemented | Implemented | |
| Bulk operations | Batch screen | Implemented | |

## H. Custom application lists

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| Create lists | `ListRepository.create` | Implemented | |
| Rename lists | `rename` | Implemented | |
| Delete lists | `delete` | Implemented | |
| Add apps by name | iTunes resolution | Implemented | |
| Add apps by numeric ID | `addByIds` | Implemented | |
| Import supported list formats | `Name: ID` or `ID` text files | Implemented | |
| Export lists | `Name: ID` text via SAF | Implemented | |
| Remove individual apps | `removeApp` | Implemented | |
| Detect duplicates | `AddResult.duplicates` | Implemented | |
| Validate IDs | Numeric validation + iTunes lookup | Implemented | |

## I. Batch operations

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| Select multiple apps | Checkboxes | Implemented | |
| Acquire selected | Sequential with per-app status | Implemented | |
| Download latest | Enqueue | Implemented | |
| Select versions for multiple apps | Versions queue | Implemented | |
| Download multiple historical versions | Versions multi-select | Implemented | |
| Process from purchase history | Batch source = History | Implemented | |
| Per-app status | `OperationEntity` rows | Implemented | |
| One failure does not stop the batch | Per-item try/catch | Implemented | |
| Pause/resume/cancel | Batch controls | Implemented | |
| Retry failed / clear completed | Batch controls | Implemented | |
| Run across all accounts | "All accounts" switch | Implemented | Acquire and download iterate every connected account. |

## J. Local IPA library

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| Browse downloaded IPAs | Library screen | Implemented | |
| Search by filename/app name | Local filter | Implemented | |
| File size | `LibraryEntity.sizeBytes` | Implemented | |
| Application version | From Info.plist | Implemented | |
| Bundle identifier | From Info.plist | Implemented | |
| Minimum iOS | From Info.plist | Implemented | |
| Download date | File timestamp | Implemented | |
| Sort/filter | Name/date/size, verified/unverified | Implemented | |
| Rename | Filesystem + DB rename | Implemented | |
| Delete | Filesystem + DB delete | Implemented | |
| Share | FileProvider + SAF chooser | Implemented | |
| Export | SAF `CreateDocument` | Implemented | |
| Open details | Inspector | Implemented | |
| Import existing IPAs | SAF `OpenDocument` | Implemented | |
| Metadata from the archive, not filename | `IpaInspector` | Implemented | |

## K. IPA analysis and compatibility

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| Info.plist | Binary + XML readers | Implemented | |
| CFBundleIdentifier | Implemented | Implemented | |
| CFBundleDisplayName | Implemented | Implemented | |
| CFBundleShortVersionString | Implemented | Implemented | |
| CFBundleVersion | Implemented | Implemented | |
| MinimumOSVersion | Implemented | Implemented | |
| Supported device families | UIDeviceFamily mapping | Implemented | |
| Architecture information | Mach-O thin/fat parser | Implemented | arm64, arm64_32, armv7, x86_64, i386. |
| Embedded application metadata | Provisioning profile + entitlements | Implemented | Team, app ID, get-task-allow, beta, device count. |
| Compatibility report | `IpaInspector.evaluate` | Implemented | Minimum OS, architecture, signing presence, installability. |
| Distinguish min OS / arch / signing / installability | Report sections | Implemented | |
| Never claim installability from min OS alone | `installable` requires all three | Implemented | |

## L. IPA installation and device communication

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| USB device detection | `UsbManager` vendor 0x05AC | Implemented | Detection only. |
| Device information | Vendor/product/serial/protocol | Partial | Full lockdownd info requires pairing. |
| Wi-Fi device connection | Not possible without usbmuxd | Unsupported | |
| Connected-device inventory | Not possible without pairing | Unsupported | |
| Install IPA | Not possible from Android | Unsupported | See the exact limitation below. |
| Installation progress/errors | N/A | Unsupported | No fake install button. |

### Why installation is unsupported on Android

iOS installation uses Apple's `lockdownd` and `installation_proxy` protocols over USB,
which require `usbmuxd`, TLS pairing records, and `libimobiledevice`. A normal Android app
cannot provide these:

- Android has no `usbmuxd` daemon or pairing-record directory.
- Raw USB bulk endpoints are restricted; `UsbManager` exposes control/bulk transfers but
  not the host stack Apple's protocol expects.
- `libimobiledevice` is not designed for Android's Bionic libc and USB stack.
- Even with a ported library, the device must trust the host and store a pairing record,
  which Android has no privileged location for.

**Appora's alternative:** detect the device, inspect the IPA for compatibility and
signing, then export/share the IPA to a computer running AltStore, Sideloadly, or
`ideviceinstaller`. The Device Manager screen explains this and never pretends an install
succeeded.

## M. Settings and miscellaneous

| Original feature | Appora | Status | Notes |
| --- | --- | --- | --- |
| Theme/appearance | System/light/dark/AMOLED + dynamic color | Implemented | |
| Language selector | Follows Android system language | Partial | Original had RU/EN toggle. |
| Engine diagnostics | Binary/ABI/version/state/cache | Implemented | |
| Parallelism | 1–12 concurrent version lookups | Implemented | |
| Proxy | HTTP(S) proxy passed to engine | Implemented | |
| Download location | App storage (required by engine) | Partial | SAF tree not usable for engine output; export via SAF. |
| Simultaneous downloads | 1–5 setting stored | Partial | WorkManager may run fewer depending on OS constraints. |
| Mobile-data policy | Setting enforced in worker | Implemented | |
| Verify downloads | CRC + Info.plist | Implemented | |
| Notifications | Channel + permission request | Implemented | |
| Privacy wipe | Accounts, downloads, library, settings | Implemented | |
| Update check | Not implemented | Unsupported | No in-app updater; update the APK manually. |
| Debug mode | Timber debug tree | Partial | Engine `--debug` not exposed. |
| IPA installer mode | Not supported | Unsupported | See above. |
| Rename/move IPAs | Library rename + download naming | Implemented | |
| Purchase-date sorting | Purchases sorted by date | Implemented | |
| Proxy support | Engine environment | Implemented | |
| Original AppsList.txt | Bundled asset | Implemented | |
| Custom list file | Imported as a custom list | Implemented | |
