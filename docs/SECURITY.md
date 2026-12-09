# Security Model

## 1. Principles

1. **Apple credentials go only to Apple.** Appora has no account server, no analytics,
   no telemetry, and no third-party SDK that receives credentials.
2. **No plaintext secrets at rest.** The Apple ID password is never written to disk. The
   engine's keychain passphrase is random per account and wrapped by the Android Keystore.
3. **No secrets in logs.** Passwords, tokens, cookies, and 2FA codes are never logged.
4. **No fake security.** Unsupported operations (notably iOS installation) are reported as
   unsupported, not simulated.
5. **Least privilege.** Appora requests only INTERNET, network state, foreground service,
   notifications, and legacy storage permissions capped at old API levels.

## 2. Credential flow

```
User types Apple ID + password
        │
        ▼
AddAccountSheet (Compose)
        │  in-memory only
        ▼
AccountViewModel ──► AccountRepository.addAccount()
        │
        ▼
IpatoolEngine.login()
        │  stdin pipe (never argv)
        ▼
libappora-engine.so ──HTTPS──▶ Apple
        │
        ├── encrypted session file in <HOME>/.ipatool (or XDG state)
        └── structured JSON result (name, email, storefront)
```

The password is not stored in Room, DataStore, SharedPreferences, or the Keystore. It
exists only in the ViewModel memory for the duration of the sign-in attempt.

## 3. Keychain passphrase

- Generated per account: 32 bytes from `SecureRandom`, Base64url.
- Stored as AES-256-GCM ciphertext in private SharedPreferences.
- The AES key is generated inside the Android Keystore with
  `PURPOSE_ENCRYPT | PURPOSE_DECRYPT`, GCM, no padding, 256-bit, randomized encryption
  required, and no export.
- The passphrase is passed to the engine through `IPATOOL_KEYCHAIN_PASSPHRASE`, never
  through argv.
- The engine uses the passphrase to encrypt its own session file (PBKDF2-SHA256 +
  AES-256-GCM). Without the passphrase, the session file is unreadable.
- On logout, the state directory and the passphrase entry are deleted.

## 4. Account isolation

Each account gets:

```
filesDir/engine/accounts/<uuid>/
├── .ipatool/          encrypted session, cookies, persisted machine-id guid
├── state/             XDG state (ipatool/ holds keyring + machine-id when XDG is used)
└── data/              XDG data
```

The persisted `machine-id` is a generated locally-administered unicast MAC (never the
device's real hardware address, which Android does not expose) and is deleted with the
account state on sign-out.

`HOME`, `XDG_STATE_HOME`, and `XDG_DATA_HOME` are set per process. Accounts cannot read
each other's state. Switching accounts changes only the active row and the next engine
environment; no files are copied between accounts.

## 5. Network

| Destination | Purpose | Credentials |
| --- | --- | --- |
| Apple App Store endpoints | Auth, search, purchase, history, versions, download | Apple session cookies/tokens, TLS |
| `itunes.apple.com` | Public catalog enrichment | None |
| GitHub / Apple CDN | Engine runtime assets on first download | None |

The user may configure an HTTP(S) proxy in Settings; it is applied to the engine
environment. Appora does not add a VPN or intercept traffic.

## 6. Logging

- Timber is planted only in debug builds.
- The engine's stdout/stderr are captured in memory for the current call, parsed into
  structured results, and discarded. They are not written to disk.
- Error messages shown to the user are categorized and sanitized; raw engine errors may
  contain Apple's message but never the password or 2FA code.
- No crash-reporting SDK is bundled.

## 7. Storage and backup

- `allowBackup="false"` and data-extraction rules exclude shared preferences, files, and
  the database from cloud backup and device transfer.
- Downloaded IPAs live in app-private storage. Sharing uses a `FileProvider` with a
  narrow `<files-path>` mapping (`downloads/`, `library/`, `cache/exports/`).
- Export uses the Storage Access Framework; the user chooses the destination.
- Account state is excluded from backup because it contains encrypted sessions and the
  keychain passphrase ciphertext.

## 8. Permissions

| Permission | Justification |
| --- | --- |
| INTERNET | Apple and iTunes requests. |
| ACCESS_NETWORK_STATE | Metered-network policy and connectivity checks. |
| ACCESS_WIFI_STATE | Network diagnostics. |
| FOREGROUND_SERVICE / FOREGROUND_SERVICE_DATA_SYNC | Download progress notification. |
| POST_NOTIFICATIONS | Android 13+ notification permission. |
| RECEIVE_BOOT_COMPLETED | WorkManager rescheduling. |
| WAKE_LOCK | WorkManager. |
| READ/WRITE_EXTERNAL_STORAGE (maxSdk 29/32) | Legacy import/export on old Android versions. |
| USB host feature (optional) | Device detection; not required. |

## 9. Threat model and residual risks

| Risk | Mitigation | Residual |
| --- | --- | --- |
| Malicious app on the same device reading app storage | Android sandbox + private directories | Rooted devices can read everything. |
| Credential phishing | Appora only talks to Apple; no WebView login | User must install the APK from a trusted source. |
| Keystore key loss (device reset) | Passphrase ciphertext becomes undecryptable; user signs in again | Sessions are lost, not exposed. |
| Apple endpoint change | Error mapping; no silent retry storms | Feature may stop working until the engine is updated. |
| Rate limiting / account lock | Explicit error messages; no automatic retry of auth | User must wait or unlock the account. |
| Malicious proxy | User-configured proxy sees traffic | User responsibility; TLS still protects credentials from passive observers unless the proxy terminates TLS with a trusted cert. |
| GPL compliance | Engine is a separate process; source and notices provided | Distributors must comply with GPLv2 for the Unicorn component. |

## 10. Responsible disclosure

If you find a vulnerability in Appora, do not open a public issue with exploit details.
Contact the maintainer privately and allow time for a fix. The project does not collect
credentials and has no server-side attack surface, but client-side credential handling
should still be treated as sensitive.
