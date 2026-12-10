# Requirements — Kyuri Vault OSS

Document version: 0.1 · Scope: Open Source version for GitHub.

Related documents: [User stories](oss-user-stories.md) · [Traceability](traceability.md) · [Local database](../architecture/oss-local-database.md) · [SDK API](../architecture/oss-sdk-api.md)

> **Normative source.** The OpenSpec specs in [`openspec/specs/`](../../openspec/specs/) are the normative reference for system behavior. This document gives the product context and the origin of each requirement; if it and a spec disagree, the spec wins and this document is corrected. [Traceability](traceability.md) maps each RF and RNF to the spec requirement that covers it.

## 1. Vision

Kyuri Vault OSS is a personal vault for Android that stores logins, cards, Wi-Fi networks and secure notes **only on the device**, encrypted with hardware-backed keys. Its second goal is to serve as a public reference of mobile security best practices in Kotlin, with tests that prove it.

## 2. Scope

**Included in the OSS**
- Encrypted local vault, protected by a 6-digit PIN (entered on a numeric keypad with shuffled digits) and biometrics.
- Four entry types: Login, Card, Wi-Fi and Secure note.
- Create, list, search, view, reveal, copy, edit and delete entries.
- Password generator.
- Export and import of an encrypted backup.
- `:vault-sdk` (all security logic) + `:app` (UI only) architecture.

**Out of scope for the OSS**
- User accounts, server or sync between devices.
- Features reserved for a future Store version.
- Telemetry, analytics or ads of any kind.
- iOS.

### 2.1 Differences from the current prototype

The canvas prototype shows some elements that this specification leaves out of v1. They must be removed or marked as future when implementing:

| Prototype element | Decision for v1 |
|---|---|
| Wi-Fi: "Red oculta" ("Hidden network") toggle and QR code button | Out of v1. Wi-Fi fields are Name, Password and Security. |
| Edit: "Historial de contraseñas" ("Password history") | Out of v1. It would require another table. |
| Card and Note: per-entry biometrics toggle | Replaced by a fixed rule: revealing the CVV, number and note content always requires re-authentication (RF-15). |
| Security: SSL pinning card | Kept as a technical demonstration of the network module (RNF-14). No user feature uses the network. |
| Unlock with master password | Replaced by a 6-digit PIN with a shuffled keypad (RF-01, RF-03, RF-03a). |
| Lock button in the vault's top bar | Moves to the bottom of the screen (RF-06). |
| Security screen and Generator tab | Completed: content defined in section 5.6 and in RF-19/RF-19a. |

## 3. Actors

| Actor | Description |
|---|---|
| User | Person who owns the device and the vault. The only user. |
| Android system | Provides Keystore, biometrics, clipboard and app lifecycle. |
| Attacker (for the threat model) | Someone holding the phone, with access to a copy of the files, or a malicious app on the same device. |

## 4. Entry types and fields

| Type | Field | Required | Secret (encrypted per field and revealed with re-authentication) |
|---|---|---|---|
| **Login** | Name | Yes | No |
| | Username | No | No |
| | Password | Yes | Yes |
| **Card** | Card name | Yes | No |
| | Cardholder | Yes | No |
| | Card number | Yes | Yes (the last 4 digits are shown) |
| | Expiry date | Yes | No |
| | CVV | Yes | Yes |
| **Wi-Fi** | Name | Yes | No |
| | Password | Yes, except open network | Yes |
| | Security (WPA3, WPA2, WEP, Open) | Yes | No |
| **Secure note** | Title | Yes | No |
| | Content | Yes | Yes |

The validation rules for each field are in section 6 of the database document.

## 5. Functional requirements

MoSCoW priority: **M** must, **S** should, **C** could.

### 5.1 Initial setup

| ID | Requirement | Priority |
|---|---|---|
| RF-01 | On first launch, the app asks to create a 6-digit PIN and repeat it. It rejects trivial PINs (all six digits equal, sequences such as 123456 or 654321, repetitions such as 121212 and a list of the most common ones). It warns that the PIN **cannot be recovered** if forgotten and no biometrics are active. | M |
| RF-02 | After creating the PIN, the app offers to enable biometric unlock. If the device has no strong biometrics (class 3), the option does not appear. | M |

### 5.2 Unlock and session

| ID | Requirement | Priority |
|---|---|---|
| RF-03 | The vault is unlocked with biometrics (if active) or with the PIN. | M |
| RF-03a | The PIN is entered on the app's own numeric keypad (not the system keyboard, so it does not go through third-party keyboards), with digits 0–9 randomly distributed across the ten positions. The layout is reshuffled every time the keypad appears: when opening the app, when returning from background, after a failed attempt and on every re-authentication. The SDK generates it with `SecureRandom` (Fisher–Yates). | M |
| RF-03b | The keypad does not show the digits: only how many have been entered (6 dots). Keys are not highlighted after being pressed. The PIN is confirmed with the ✓ key once all six digits are entered. There is a key to delete the last digit and a fingerprint button for biometric unlock. | M |
| RF-04 | After 5 consecutive failed PIN attempts, attempts are blocked with an increasing wait: 30 s after the 5th, 1 min after the 6th, 5 min after the 7th, 15 min after the 8th and 1 h from the 9th onward. The counter survives closing the app and resets on a successful unlock. | M |
| RF-05 | The vault locks itself after a configurable idle time (1 minute by default) and when the app stays in background longer than that time. | M |
| RF-06 | The user can lock the vault at any time with the lock button located at the bottom of the vault screen, within thumb reach. | M |
| RF-07 | If the fingerprints or faces enrolled in the system change, biometrics are invalidated: the app asks for the PIN and offers to re-enable them. | M |

### 5.3 Entry management

| ID | Requirement | Priority |
|---|---|---|
| RF-08 | The user creates entries of the four types with the fields of section 4. They can change the type in the form before saving. | M |
| RF-09 | Validation errors are shown next to the field and block saving. An expired card can be saved, with a warning. | M |
| RF-10 | The vault lists all entries, from most recently modified to oldest, with name, type and a non-secret subtitle (username, `•••• 1234`, network security or "Nota" ("Note")). | M |
| RF-11 | The user searches entries by name, and by username for Logins, case-insensitively. | M |
| RF-12 | The user filters the list by entry type. | S |
| RF-13 | Tapping an entry opens its detail with non-secret fields visible and secrets masked. | M |
| RF-14 | The user edits any field of an entry after re-authenticating, because the form loads the decrypted secrets. They cannot change its type after creation. | M |
| RF-15 | Revealing a secret requires re-authentication (biometrics or PIN) at that moment. The revealed secret hides itself after 15 seconds or when leaving the screen. | M |
| RF-16 | The user copies a field to the clipboard. Copying a secret requires re-authentication (RF-15). The clipboard is cleared after 30 seconds and the content is marked as sensitive so Android does not show it in the preview. | M |
| RF-17 | The user deletes an entry after confirming in a dialog that names the entry. Deletion is permanent. | M |
| RF-18 | When editing or creating, the user sees a strength indicator for Login and Wi-Fi passwords. | S |

### 5.4 Password generator

| ID | Requirement | Priority |
|---|---|---|
| RF-19 | From the Generator tab of the bottom bar (Vault, Generator, Security) and from the regenerate icon of the password field in the Login and Wi-Fi forms, the user generates a password with a length of 8 to 64 (20 by default) and chooses uppercase, lowercase, digits and symbols. At least one set must be active, and the password includes at least one character from each active set. | M |
| RF-19a | In the Generator tab, the user copies the generated password (the clipboard is cleared according to RF-16) or saves it as a new Login with the password already filled in. When opened from a form's password field, the button is «Usar esta contraseña» ("Use this password") and returns the value to the form, without saving anything. No history of generated passwords is kept. | S |
| RF-20 | The generator uses `SecureRandom` and picks characters without modulo bias. | M |
| RF-21 | The generator offers passphrases (4 to 8 words from the EFF list, 5 by default), with a separator, an option to capitalize and to include a number. | S |

### 5.5 Security and backup

| ID | Requirement | Priority |
|---|---|---|
| RF-22 | The Security screen shows the real state: whether the key is in StrongBox or TEE, whether biometrics are active, the lock timeout and the encryption format version. | S |
| RF-23 | The user changes their PIN after re-authenticating with the current PIN or with biometrics. Only the VK is re-wrapped with a new salt; entries are not re-encrypted. | M |
| RF-24 | The user enables or disables biometrics after authenticating. | M |
| RF-25 | The user exports an encrypted backup with its own export password of at least 12 characters (never the PIN), after re-authenticating. The file is saved wherever they choose with the system picker (SAF). | S |
| RF-26 | The user imports a backup: the app asks for the export password, validates the file before touching the vault and imports nothing if verification fails. Imported entries are added to the existing ones. | S |
| RF-27 | The user deletes the whole vault (DB, key file and Keystore key) after re-authenticating and typing a confirmation phrase. | S |
| RF-28 | Optional: delete the vault after 10 consecutive failed PIN attempts. Disabled by default; enabling it explains the risk of losing the data. | C |

### 5.6 Security screen content

The screen is organized in sections, from most used to most sensitive. Each row states the requirement that backs it.

| Section | Rows | Requirement |
|---|---|---|
| Access | Change PIN · Biometric unlock (toggle) · Auto-lock (30 s, 1, 5 or 15 min) · Delete the vault after 10 failed attempts (toggle, off) | RF-23, RF-24, RF-05, RF-28 |
| Privacy | Clipboard clearing (15, 30 or 60 s; 30 s by default) · Screenshots blocked (informational, always on) | RF-16, RNF-05 |
| Backup | Export encrypted backup · Import backup | RF-25, RF-26 |
| Encryption status | Key location (StrongBox or TEE) · Algorithm and format version · SSL pinning (technical demonstration of the network module) | RF-22, RNF-14 |
| Danger zone | Delete the whole vault | RF-27 |
| About | Version · MIT license · Source code | — |

## 6. Non-functional requirements

### 6.1 Security

| ID | Requirement |
|---|---|
| RNF-01 | The DB file is encrypted with SQLCipher, and secrets are additionally encrypted with AES-256-GCM per field, with a unique IV per write and AAD that binds each blob to its entry and column. |
| RNF-02 | The PIN is never the only input to the derivation: it is processed with Argon2id (64 MiB, 3 iterations, parallelism 1) and the result is combined with a device-bound Keystore secret (HMAC with a non-exportable key). A 6-digit PIN has only 1,000,000 combinations (about 20 bits), so without that secret anyone with a copy of the files could try them all off the device. The PIN is never stored or logged. |
| RNF-03 | The Keystore key is non-exportable, requires strong biometrics on every use, is invalidated when biometrics change and uses StrongBox when available. |
| RNF-04 | The Vault Key only exists in memory while the vault is open and is overwritten with zeros on lock. Decrypted secrets are handled as `ByteArray`/`CharArray` and cleared after use, not as `String` in the SDK layer. |
| RNF-05 | `FLAG_SECURE` is active on all screens: no screenshots, recordings or preview in recents. |
| RNF-06 | `allowBackup="false"` and data extraction rules that exclude everything. The only backup is the encrypted export of RF-25. |
| RNF-07 | The app does not request the `INTERNET` permission in the OSS production flavor. No data leaves the device. |
| RNF-08 | No secrets, keys or entry contents are written to logs. Release builds strip debug logs with R8. |
| RNF-09 | Secret fields disable keyboard suggestions and learning (`IME_FLAG_NO_PERSONALIZED_LEARNING`, no autocorrect). |
| RNF-10 | The repository passes a secret scan (gitleaks) in CI. It contains no real keys or certificates. |

### 6.2 Architecture

| ID | Requirement |
|---|---|
| RNF-11 | All security logic lives in `:vault-sdk`. `:app` only contains UI and ViewModels, and cannot access keys, entities or encrypted blobs. |
| RNF-12 | The SDK's public API is compiled with `explicitApi()` and returns typed (`sealed`) results instead of throwing exceptions with internal details. |
| RNF-13 | The rules (lock, re-authentication, clipboard, attempts) are defined in a `SecurityPolicy` that the SDK enforces in a single place. The app can tighten them, never relax them below the minimums. |
| RNF-14 | The network module includes SSL pinning with OkHttp `CertificatePinner` and `network_security_config`, with a primary and a backup pin. In the OSS it is demonstrated with tests against MockWebServer, not with a user feature. |

### 6.3 Quality

| ID | Requirement |
|---|---|
| RNF-15 | SDK test coverage ≥ 80 % of lines, with unit tests (NIST/Wycheproof vectors, validations, policy) and instrumented tests (Keystore, encrypted DB, migrations). |
| RNF-16 | CI on GitHub Actions runs build, tests, detekt, lint and gitleaks on every PR. |
| RNF-17 | DB migrations never destroy data and each one has its test. |

### 6.4 Performance and compatibility

| ID | Requirement |
|---|---|
| RNF-18 | Biometric unlock in under 500 ms after the fingerprint is confirmed. PIN unlock in under 1.5 s on a mid-range device. |
| RNF-19 | The list and search respond in under 100 ms with 1,000 entries, without decrypting secrets. |
| RNF-20 | `minSdk` 30 (Android 11), because of `setUserAuthenticationParameters` and the stable biometrics API. `targetSdk` at the latest stable level. |

### 6.5 Usability and accessibility

| ID | Requirement |
|---|---|
| RNF-21 | Touch targets of at least 48 dp, text contrast of at least 4.5:1 and TalkBack labels on all icon buttons. Masked secrets are announced as "oculto" ("hidden"), never reading the characters. |
| RNF-22 | Spanish is the primary UI language and English the second; all texts live in string resources (`values/` in Spanish, `values-en/` in English). |
| RNF-23 | If TalkBack is active, the PIN is entered on a fixed-layout keypad: the shuffled layout cannot be explored with a screen reader and it would read the digits aloud. It is an explicit trade-off between accessibility and resistance to observation, and is documented in the threat model. |

## 7. Assumptions and risks

| Type | Description |
|---|---|
| Assumption | A single user and a single vault per device. |
| Assumption | The user accepts that forgetting the PIN without active biometrics means losing the vault. |
| Risk | A rooted device or an app hooked at runtime can read secrets while the vault is open. It is documented in the threat model; the OSS does not try to prevent it. |
| Risk | The PIN has only 1,000,000 combinations. The real protection is the Keystore secret plus the increasing wait: without the device no brute force is possible, and with it, without root, each attempt costs time. On a rooted device, or with the app hooked, the attacker can ask the app once for the value derived from the Keystore (it depends on the salt, not the PIN), take it away and try the PINs on their own machine, without waits or attempt limits. Only the cost of Argon2id per attempt slows them down: with 64 MiB and 3 iterations it is estimated at a few hours for the 1,000,000 PINs on a desktop machine, without specialized hardware. The OSS does not prevent it and it is documented. Product decision: the 6-digit PIN is kept and no long password is offered as an alternative. That is why the exported backup, which leaves the device, requires a long password and never the PIN. |
| Risk | Argon2id parameters that are too high on low-end devices can exhaust memory. The SDK does not calibrate or lower them: it records the policy KDF parameters in `vault.keys` when creating the vault, uses exactly those values on every unlock, and returns `InsufficientMemory` when the memory cannot be allocated. |

## 8. Traceability

| Requirement | Stories | Data |
|---|---|---|
| RF-01, RF-02 | HU-01, HU-02 | `vault.keys` |
| RF-03 to RF-07, RF-03a, RF-03b | HU-03 to HU-07 | `vault.keys` (`failed_attempts`, `lockout_remaining_ms`) |
| RF-08, RF-09 | HU-08 to HU-11 | `entries` + detail tables |
| RF-10 to RF-12 | HU-12, HU-13 | `entries`, `login_details.username`, `card_details.card_last4` |
| RF-13 | HU-14 | All |
| RF-14 | HU-15 | All; `updated_at` |
| RF-15, RF-16 | HU-16, HU-17 | `*_enc` columns |
| RF-17 | HU-18 | `ON DELETE` cascade |
| RF-18 | HU-08, HU-10 | — |
| RF-19, RF-19a, RF-20, RF-21 | HU-19 | — |
| RF-22 to RF-24 | HU-20, HU-21 | `vault.keys` |
| RF-25, RF-26 | HU-22, HU-23 | Backup key |
| RF-27 | HU-24 | DB, `vault.keys`, Keystore |
| RF-28 | HU-05 | `vault.keys` |
