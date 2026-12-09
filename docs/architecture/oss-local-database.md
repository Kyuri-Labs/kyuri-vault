# Local database — Kyuri Vault OSS

Document version: 0.1 · Scope: Open Source version (no accounts, no network, no sync).

## 1. Decisions

| Topic | Decision | Reason |
|---|---|---|
| Engine | Room on top of SQLCipher 4 | Room provides types and migrations; SQLCipher encrypts the whole file (pages, indexes, journal). |
| Two-layer encryption | File encrypted with SQLCipher **and** secret fields encrypted with AES-256-GCM | If someone obtains the DB key (memory dump with the vault open), the secrets stay encrypted. |
| Model | Common `entries` table + one detail table per type | Typed columns that can be validated per type, instead of a generic JSON. |
| Identifiers | UUID v4 as text | Reveals neither order nor number of entries; eases a future sync. |
| Dates | Epoch in UTC milliseconds (`INTEGER`) | No time zone ambiguity. |
| Deletion | Physical (`DELETE` + `ON DELETE CASCADE`) | The OSS does not sync, so tombstones are not needed. `PRAGMA secure_delete = ON` is executed. |
| Key material | **Outside** the DB, in its own file | The DB cannot store the key that opens it. |

## 2. Key hierarchy

Unlocking uses a 6-digit PIN: only 1,000,000 combinations. That is why the PIN is **never** the only input to the derivation. It is combined with a secret that only this device's Keystore can produce.

```
PIN ──Argon2id(salt, params)──► pin_secret ──┐
                                             ├─ HKDF("kyuri/kek-pin/v1") ─► KEK_pin ─┐
Keystore HMAC kyuri_vault_pin_v1 (non-exportable)                                    │
  HMAC(salt ‖ "kyuri/device/v1") ─► device_secret ─┘                                  ├─ wrap ─► Vault Key (VK)
                                                                                      │
Keystore AES kyuri_vault_wrap_v1 (biometrics) ────────────────────────────────────────┘
                                                        │ HKDF-SHA256
                                      ┌─────────────────┴─────────────────┐
                                      ▼                                   ▼
                         DB key (SQLCipher raw key, §2.2)     Field key (AES-256-GCM)
                         info = "kyuri/db/v1"                 info = "kyuri/field/v1"
```

**Construction** (implemented in `:vault-sdk` internals by change `encryption-and-keys`; the creation and unlock flows that call it arrive in change 3):

| Value | Construction |
|---|---|
| `salt` | 16 bytes from `SecureRandom`, one per vault (stored in `vault.keys`, §2.1) |
| `pin_secret` | Argon2id v0x13 over the PIN as ASCII digit bytes, `salt`, the policy `kdf` parameters, 32 bytes |
| `device_secret` | Keystore HMAC-SHA256 (`kyuri_vault_pin_v1`) over `salt ‖ "kyuri/device/v1"` |
| `KEK_pin` | HKDF-SHA256 (IKM = `pin_secret ‖ device_secret`, salt = `salt`, info = `"kyuri/kek-pin/v1"`, L = 32) |
| `VK` | 32 bytes from `SecureRandom` |
| wrapped VK | `0x01 ‖ IV(12) ‖ AES-256-GCM_KEK(VK, AAD = "kyuri/vk-wrap/v1") ‖ tag(16)`, 61 bytes |
| DB key | HKDF-SHA256 (IKM = VK, salt = empty, info = `"kyuri/db/v1"`, L = 32) |
| Field key | HKDF-SHA256 (IKM = VK, salt = empty, info = `"kyuri/field/v1"`, L = 32) |

- Both secrets enter the KEK derivation, so neither the PIN alone nor the Keystore key alone produces the KEK.
- HKDF is RFC 5869 extract-and-expand over `javax.crypto.Mac("HmacSHA256")`, implemented in the SDK and checked against the RFC vectors. No third-party crypto library is used.
- Argon2id runs one derivation at a time per process (a process-wide semaphore), always with the validated policy parameters and never with lowered ones. If the memory cannot be allocated, the operation returns `VaultError.InsufficientMemory`.
- Every AES-GCM encryption in the SDK (the VK wrap and every field) uses a new random 96-bit IV from `SecureRandom`. No SDK API accepts an IV from a caller, so a caller cannot repeat one.
- The **VK** (256 random bits) only exists in memory while the vault is unlocked, and is overwritten with zeros on lock.
- `kyuri_vault_pin_v1`: Keystore HMAC-SHA256 key, non-exportable, StrongBox if the device has it (the SDK tries StrongBox first and falls back to the TEE when it is unavailable). It does not require user authentication, because it must be usable with the PIN. Without it the PIN is useless.
  - **Usable only while the device is unlocked.** The key is created with `setUnlockedDeviceRequired(true)`. Every legitimate use (creation, unlock, re-authentication, PIN change) happens with the user at an unlocked device, so no flow is lost. A process that keeps running while the phone is locked cannot ask the Keystore for device secrets: the SDK reports `VaultError.Locked` (not counted as a failed attempt) and returns no secret. This narrows the hooked-app risk below to the time the phone is unlocked.
  - **Limitation:** on a device without a secure lock screen there is no locked state, so the flag has no effect. The key still works and this protection does not exist there. The Security screen recommends a screen lock (RF-22).
  - A missing or permanently invalidated key is reported as `VaultError.KeyInvalidated`; other Keystore or provider errors as `VaultError.Storage(IO)`, which is treated as transient.
- `kyuri_vault_wrap_v1`: AES-256-GCM, non-exportable, StrongBox if available, `setUserAuthenticationParameters(0, BIOMETRIC_STRONG)` and invalidation if the enrolled fingerprints change. If it is invalidated, the vault still opens with the PIN and re-enabling biometrics is offered.
- **Residual risk (`SecretKeySpec`).** `javax.crypto.spec.SecretKeySpec` copies the key bytes it receives, and on Android its `destroy()` is not supported. The SDK wraps a key in a `SecretKeySpec` only for the duration of one operation and zeroes its own source arrays, but the copy inside the provider cannot be cleared from the SDK. This is accepted and documented, like the rooted-device risk below.
- Argon2id here only makes each attempt more expensive. The real resistance comes from two things: the Keystore secret and the attempt limit.
- The exported backup does **not** use the VK or the PIN: it is encrypted with a key derived with Argon2id from an export password of at least 12 characters.

**What it achieves and what it does not**

| Scenario | Result |
|---|---|
| Someone copies `kyuri_vault.db` and `vault.keys` to another device | They cannot try PINs: `device_secret` is missing, and it never leaves the hardware. |
| Someone has the phone and tries PINs by hand | Increasing wait from 30 s to 1 h from the 5th failure, and optional wipe at the 10th. |
| Someone edits `failed_attempts`, `lockout_remaining_ms` or the stored settings to skip the waits or relax the timeouts | The MAC with a Keystore key does not match, the maximum wait is applied and the settings fall back to the policy defaults. |
| Someone changes the system date or time, or reboots the device, to shorten a wait | The wait is measured with a monotonic clock and stored as a remaining duration, so neither shortens it (§2.1). |
| Rooted device or hooked app | It can ask the app once for the `device_secret` value (it depends on the salt, not the PIN), take it away and try the PINs on its own machine, without waits. Only the cost of Argon2id per attempt slows it down: a few hours for 1,000,000 PINs, according to the estimate. It is **not prevented** in the OSS. |
| Factory reset or deletion of the Keystore key | The vault becomes unrecoverable unless an exported backup exists. The SDK reports `VaultState.Unrecoverable` (§2.1) and the only exit is `setup.resetUnrecoverable("BORRAR")`, which destroys the DB, `vault.keys` and the Keystore keys. |

### 2.1 Key file `vault.keys`

Location: `noBackupFilesDir/vault.keys`. Versioned binary format (Protobuf or CBOR). It does not go inside the DB.

| Field | Type | Description |
|---|---|---|
| `format_version` | int | File version. Initial: `1`. |
| `kdf_algorithm` | enum | `ARGON2ID`. |
| `kdf_salt` | bytes(16) | Random salt. |
| `kdf_memory_kib` | int | Argon2id memory. Initial value: 65,536 (64 MiB), calibrated when creating the vault. |
| `kdf_iterations` | int | Iterations. Initial value: 3. |
| `kdf_parallelism` | int | Parallelism. Initial value: 1. |
| `vk_wrapped_by_pin` | bytes(61) | `0x01 ‖ IV(12) ‖ AES-256-GCM(KEK_pin, VK, AAD = "kyuri/vk-wrap/v1") ‖ tag(16)` (construction table in §2). |
| `pin_hmac_alias` | string | Alias of the Keystore HMAC key (`kyuri_vault_pin_v1`). |
| `vk_wrapped_by_biometric` | bytes? | Same, with the Keystore key. Null if biometrics are disabled. |
| `keystore_alias` | string? | Alias of the biometric key. |
| `failed_attempts` | int | Consecutive failed unlock attempts. Incremented and persisted **before** the PIN is verified; reset to 0 only after a successful verification. |
| `lockout_remaining_ms` | long | Remaining lockout wait in milliseconds; `0` when there is no active wait. It is a duration, never an epoch timestamp (see "Lockout timing" below). |
| `wipe_after_failures` | bool | If true, the vault is wiped at the 10th consecutive failure. False by default. |
| `auto_lock` | enum | Auto-lock time: `SECONDS_30`, `MINUTES_1`, `MINUTES_5` or `MINUTES_15`. Default `MINUTES_1`. |
| `clipboard_timeout` | enum | Clipboard clearing time: `SECONDS_15`, `SECONDS_30` or `SECONDS_60`. Default `SECONDS_30`. |
| `attempts_mac` | bytes(32) | HMAC with a Keystore key over `failed_attempts ‖ lockout_remaining_ms ‖ wipe_after_failures ‖ auto_lock ‖ clipboard_timeout`. If it does not match, it is treated as tampering: the maximum wait is applied and `auto_lock` and `clipboard_timeout` fall back to the policy defaults. Compared in constant time (`MessageDigest.isEqual`). |
| `created_at` | long | Vault creation. |

The attempt counter lives here because it is checked **before** the DB can be opened. `auto_lock` and `clipboard_timeout` live here, under the same MAC, so that editing the file cannot relax them. They are loaded while the state is `Initializing`, so `preferences` already holds the stored values when the vault leaves that state. `biometricEnabled` is not stored: it is derived from `vk_wrapped_by_biometric`. No secret (PIN, VK, KEK, DB key) is ever stored in clear in this file.

**Atomic write and recovery copy.** Every write of `vault.keys` goes through the platform `android.util.AtomicFile` (write a new file, `fsync`, rename), with no new dependency. Before each write, the current committed file is copied to `noBackupFilesDir/vault.keys.prev`, also atomically. An interrupted write therefore leaves either the previous content or the new complete content, never a mix. AtomicFile's own legacy backup is not relied on: since API 30 it no longer keeps a backup after a successful commit, so a file corrupted later (not during a write) would otherwise have no fallback.

- **Read.** If the current file cannot be parsed, or its `format_version` is unsupported, the SDK tries `vault.keys.prev`. The vault is `Unrecoverable(KEYS_FILE_CORRUPTED)` only when both are unreadable.
- **Rollback window.** Falling back to `vault.keys.prev` loses at most the last write (the counter is persisted before verification, so the previous copy is at most one attempt behind). This is accepted.
- **MAC mismatch is not a read failure.** A file that parses but whose `attempts_mac` does not match, with a working MAC key, does not fall back to the recovery copy: the maximum wait applies (otherwise corrupting the file would be a way to reset the counter). The vault stays `Locked`.
- **Creation order.** `vault.keys` is written last, so a creation cancelled before that point leaves nothing behind (the Keystore keys are deleted).
- **Wipe order.** The wipe and `resetUnrecoverable` delete `vault.keys` and `vault.keys.prev` first, then the DB and the Keystore keys, and cannot be cancelled once started. If the process dies in between, the next start finds a DB or Keystore keys without `vault.keys` or recovery copy, deletes them and moves to `NotCreated`.

**Lockout timing.** While the process lives, the wait is anchored to `SystemClock.elapsedRealtime()` (monotonic), never to the wall clock, so changing the system date or time does not shorten or extend it. `lockout_remaining_ms` is written as a checkpoint of the remaining time when the wait starts, every 30 s while it runs and on `ON_STOP`. On load, the wait resumes from the checkpoint, which is never smaller than the real remaining time. A reboot can therefore extend a wait by at most one checkpoint interval (30 s) and never shortens it. At most about 120 writes happen for a 1 h wait, each atomic and MAC-protected.

**States that depend on this file** (`Initializing` decides among them; each is evaluated after the recovery copy has been tried):

| Situation | State |
|---|---|
| No `vault.keys` and no recovery copy, no leftovers | `NotCreated` |
| Valid file | `Locked` (with the remaining wait, if any) |
| Both copies unreadable | `Unrecoverable(KEYS_FILE_CORRUPTED)` |
| `kyuri_vault_pin_v1` missing or permanently invalidated | `Unrecoverable(KEY_INVALIDATED)` |
| Attempts MAC key missing or invalidated, so the MAC cannot be computed | `Unrecoverable(ATTEMPTS_MAC_UNVERIFIABLE)` |
| MAC mismatch with a working MAC key | `Locked` with the maximum wait (not `Unrecoverable`) |
| Transient Keystore or I/O error | `Locked`; the next operation returns `VaultError.Storage`; nothing is destroyed |

### 2.2 SQLCipher key

The DB key (HKDF, `info = "kyuri/db/v1"`) already has 256 bits. If it were passed to SQLCipher as a passphrase, SQLCipher would run PBKDF2-HMAC-SHA512 (256,000 iterations by default) on every connection it opens, adding cost and no security, and putting the unlock time budget at risk (RNF-18). The SDK therefore uses SQLCipher's raw key form:

- The key passed to `SupportOpenHelperFactory` is the ASCII bytes of `x'<64 lowercase hex>'` (67 bytes), built directly into a `ByteArray` from the 32 key bytes, **without creating a `String`**.
- `sqlcipher-android` keeps that array reference and keys **every connection it opens** with it, so the array must stay alive for the whole session. It cannot be zeroed right after opening.
- The array is held for the session and **zeroed after the database is closed** on lock (the close runs on the `io` dispatcher; the zeroing happens after it returns). The 32-byte DB key and the hex intermediate buffers are zeroed as soon as the array is built.
- The salt stays in the SQLCipher file header (default); no plaintext header is needed.
- The proof that the bytes are interpreted as a raw key, and the open-time measurement, are instrumented tests (§11).
- Opening with a wrong key maps the SQLCipher error to `VaultError.Storage(DATABASE)`. A `SQLiteFullException` raised while opening currently maps to `Storage(DATABASE)` as well; it becomes `Storage(DISK_FULL)` with the Room open path of change 4.

## 3. Encrypted field format

All `*_enc` columns store a `BLOB` with this format:

```
┌─────────┬──────────┬────────────────────────────┐
│ ver (1) │ IV (12)  │ ciphertext ‖ GCM tag (16)  │
└─────────┴──────────┴────────────────────────────┘
```

- `ver = 0x01`: AES-256-GCM with the Field key.
- Random 96-bit IV from `SecureRandom`, **new on every write**, including every edit. No SDK API takes an IV from a caller.
- **AAD** = `entry_id ‖ ":" ‖ column_name ‖ ":" ‖ ver`. It prevents copying the blob from one entry to another, or from one column to another, without verification failing.
  - `ver` in the AAD is the single byte `0x01` (the same value as the blob's first byte), not the text `"1"`.
  - `entry_id` (a UUID) and `column_name` never contain `:`, so the AAD cannot be forged by moving the separator.
- A tag, AAD or version mismatch, or a blob shorter than 29 bytes (1 + 12 + 16) or with an unknown `ver`, is reported as `VaultError.IntegrityFailure` before any plaintext is exposed.
- The plaintext is encoded in UTF-8. In memory it is handled as `ByteArray`/`CharArray` and cleared after use.

## 4. Schema

### 4.1 Diagram

```
                 ┌──────────────────────────┐
                 │ entries                  │
                 │ PK id TEXT               │
                 │    type TEXT             │
                 │    name TEXT             │
                 │    created_at INTEGER    │
                 │    updated_at INTEGER    │
                 └────────────┬─────────────┘
          1:1 ┌───────────────┼───────────────┬───────────────┐ 1:1
              ▼               ▼               ▼               ▼
      login_details    card_details    wifi_details    note_details
```

Each row of `entries` has exactly one detail row, the one matching its `type`.

### 4.2 `entries`

Common data, visible in the list. No secret lives here.

| Column | Type | Null | Constraint | Description |
|---|---|---|---|---|
| `id` | TEXT | No | PK, UUID v4 | Identifier. |
| `type` | TEXT | No | `CHECK (type IN ('LOGIN','CARD','WIFI','NOTE'))` | Entry type. |
| `name` | TEXT | No | `CHECK (length(trim(name)) BETWEEN 1 AND 100)` | Name (Login), Card name (Card), Network name (Wi-Fi) or Title (Note). |
| `created_at` | INTEGER | No | | Epoch ms. |
| `updated_at` | INTEGER | No | `CHECK (updated_at >= created_at)` | Epoch ms; updated on every edit. |

### 4.3 `login_details` — Login (Username)

| Column | Type | Null | Constraint | Business field |
|---|---|---|---|---|
| `entry_id` | TEXT | No | PK, FK → `entries.id` `ON DELETE CASCADE` | — |
| `username` | TEXT | Yes | `length ≤ 256` | Username |
| `password_enc` | BLOB | No | Format §3 | Password |

`Name` is in `entries.name`.

### 4.4 `card_details` — Card

| Column | Type | Null | Constraint | Business field |
|---|---|---|---|---|
| `entry_id` | TEXT | No | PK, FK → `entries.id` `ON DELETE CASCADE` | — |
| `holder_name` | TEXT | No | `length(trim) 1–100` | Cardholder |
| `card_number_enc` | BLOB | No | Format §3 | Card number |
| `card_last4` | TEXT | No | `CHECK (card_last4 GLOB '[0-9][0-9][0-9][0-9]')` | Last 4 digits, to show `•••• 4417` without decrypting |
| `expiry_month` | INTEGER | No | `CHECK (expiry_month BETWEEN 1 AND 12)` | Expiry date (month) |
| `expiry_year` | INTEGER | No | `CHECK (expiry_year BETWEEN 2000 AND 2099)` | Expiry date (year, 4 digits) |
| `cvv_enc` | BLOB | No | Format §3 | CVV |

`Card name` is in `entries.name`. The last 4 digits in plaintext are a usability concession, as on bank statements; the file is still encrypted by SQLCipher.

### 4.5 `wifi_details` — Wi-Fi

| Column | Type | Null | Constraint | Business field |
|---|---|---|---|---|
| `entry_id` | TEXT | No | PK, FK → `entries.id` `ON DELETE CASCADE` | — |
| `security` | TEXT | No | `CHECK (security IN ('WPA3','WPA2','WEP','OPEN'))` | Security |
| `password_enc` | BLOB | Yes | `CHECK ((security = 'OPEN') = (password_enc IS NULL))` | Password |

`Name` (the SSID) is in `entries.name`. An open network has no password, and any other requires one. `WEP` is allowed for old networks and the UI flags it as insecure.

### 4.6 `note_details` — Secure note

| Column | Type | Null | Constraint | Business field |
|---|---|---|---|---|
| `entry_id` | TEXT | No | PK, FK → `entries.id` `ON DELETE CASCADE` | — |
| `content_enc` | BLOB | No | Format §3; plaintext ≤ 64 KiB | Content |

`Title` is in `entries.name`.

### 4.7 Summary: what is encrypted at field level

| Type | Business fields | Plaintext (inside SQLCipher) | AES-GCM per-field encryption |
|---|---|---|---|
| Login | Name, username, password | Name, username | Password |
| Card | Card name, cardholder, number, expiry, CVV | Name, cardholder, last 4, expiry | Number, CVV |
| Wi-Fi | Name, password, security | Name, security | Password |
| Secure note | Title, content | Title | Content |

Rule: what is shown in the list, searched or validated without user intervention stays in plaintext. What requires re-authentication to be seen is encrypted per field.

## 5. Reference DDL

Room generates the DDL from the entities. This is the equivalent, for review:

```sql
PRAGMA foreign_keys = ON;
PRAGMA secure_delete = ON;

CREATE TABLE entries (
  id          TEXT    NOT NULL PRIMARY KEY,
  type        TEXT    NOT NULL CHECK (type IN ('LOGIN','CARD','WIFI','NOTE')),
  name        TEXT    NOT NULL CHECK (length(trim(name)) BETWEEN 1 AND 100),
  created_at  INTEGER NOT NULL,
  updated_at  INTEGER NOT NULL CHECK (updated_at >= created_at)
);
CREATE INDEX idx_entries_type       ON entries(type);
CREATE INDEX idx_entries_name       ON entries(name COLLATE NOCASE);
CREATE INDEX idx_entries_updated_at ON entries(updated_at DESC);

CREATE TABLE login_details (
  entry_id      TEXT NOT NULL PRIMARY KEY REFERENCES entries(id) ON DELETE CASCADE,
  username      TEXT CHECK (username IS NULL OR length(username) <= 256),
  password_enc  BLOB NOT NULL
);

CREATE TABLE card_details (
  entry_id         TEXT    NOT NULL PRIMARY KEY REFERENCES entries(id) ON DELETE CASCADE,
  holder_name      TEXT    NOT NULL CHECK (length(trim(holder_name)) BETWEEN 1 AND 100),
  card_number_enc  BLOB    NOT NULL,
  card_last4       TEXT    NOT NULL CHECK (card_last4 GLOB '[0-9][0-9][0-9][0-9]'),
  expiry_month     INTEGER NOT NULL CHECK (expiry_month BETWEEN 1 AND 12),
  expiry_year      INTEGER NOT NULL CHECK (expiry_year BETWEEN 2000 AND 2099),
  cvv_enc          BLOB    NOT NULL
);

CREATE TABLE wifi_details (
  entry_id      TEXT NOT NULL PRIMARY KEY REFERENCES entries(id) ON DELETE CASCADE,
  security      TEXT NOT NULL CHECK (security IN ('WPA3','WPA2','WEP','OPEN')),
  password_enc  BLOB,
  CHECK ((security = 'OPEN') = (password_enc IS NULL))
);

CREATE TABLE note_details (
  entry_id     TEXT NOT NULL PRIMARY KEY REFERENCES entries(id) ON DELETE CASCADE,
  content_enc  BLOB NOT NULL
);
```

## 6. Domain layer validations

SQL `CHECK`s are the last barrier. Before that, the SDK validates and returns typed errors that the UI shows next to the field.

| Field | Rule | Error |
|---|---|---|
| Name / Title | 1–100 characters after trimming spaces | `NameRequired`, `NameTooLong` |
| Username (Login) | Optional, ≤ 256 | `UsernameTooLong` |
| Password (Login) | 1–1024 characters | `PasswordRequired`, `PasswordTooLong` |
| Cardholder | 1–100 characters | `HolderRequired` |
| Card number | 12–19 digits after removing spaces and hyphens; passes Luhn | `CardNumberInvalid` |
| Expiry | `MM/AA` or `MM/AAAA` format (`MM/YY`, `MM/YYYY`); month 1–12. An expired card is accepted with a warning | `ExpiryInvalid`, warning `CardExpired` |
| CVV | 3 or 4 digits | `CvvInvalid` |
| Security (Wi-Fi) | One of `WPA3`, `WPA2`, `WEP`, `OPEN` | `SecurityRequired` |
| Password (Wi-Fi) | Required except `OPEN`. WPA2/WPA3: 8–63 printable ASCII characters, or 64 hexadecimal | `WifiPasswordRequired`, `WifiPasswordInvalid` |
| Content (Note) | 1 character to 64 KiB in UTF-8 | `ContentRequired`, `ContentTooLong` |

## 7. Main queries

| Use | Query | Decrypts secrets |
|---|---|---|
| Vault list | `entries` ordered by `updated_at DESC`, with `username` and `card_last4` via `LEFT JOIN` for the subtitle | No |
| Filter by type | `WHERE type = ?` | No |
| Search | `WHERE name LIKE ? ESCAPE '\'` (and `username` for Login) | No |
| Detail | Entry + its detail row | No; blobs are decrypted only when revealing or copying |
| Reveal or copy | Read a blob and decrypt it | Yes, after re-authentication |
| Create / edit / delete | Transaction over `entries` and the detail table | Encrypts on write |

Create and edit always run in **a single transaction** that touches `entries` and the detail table, so an entry is never left without its detail.

## 8. Room entities

```kotlin
enum class EntryType { LOGIN, CARD, WIFI, NOTE }
enum class WifiSecurity { WPA3, WPA2, WEP, OPEN }

@Entity(tableName = "entries", indices = [
  Index("type"), Index("name"), Index("updated_at")
])
data class EntryEntity(
  @PrimaryKey val id: String,
  val type: EntryType,
  val name: String,
  @ColumnInfo(name = "created_at") val createdAt: Long,
  @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(tableName = "login_details", foreignKeys = [ForeignKey(
  entity = EntryEntity::class, parentColumns = ["id"], childColumns = ["entry_id"],
  onDelete = ForeignKey.CASCADE)])
data class LoginDetailsEntity(
  @PrimaryKey @ColumnInfo(name = "entry_id") val entryId: String,
  val username: String?,
  @ColumnInfo(name = "password_enc") val passwordEnc: ByteArray,
)

@Entity(tableName = "card_details", foreignKeys = [ForeignKey(
  entity = EntryEntity::class, parentColumns = ["id"], childColumns = ["entry_id"],
  onDelete = ForeignKey.CASCADE)])
data class CardDetailsEntity(
  @PrimaryKey @ColumnInfo(name = "entry_id") val entryId: String,
  @ColumnInfo(name = "holder_name") val holderName: String,
  @ColumnInfo(name = "card_number_enc") val cardNumberEnc: ByteArray,
  @ColumnInfo(name = "card_last4") val cardLast4: String,
  @ColumnInfo(name = "expiry_month") val expiryMonth: Int,
  @ColumnInfo(name = "expiry_year") val expiryYear: Int,
  @ColumnInfo(name = "cvv_enc") val cvvEnc: ByteArray,
)

@Entity(tableName = "wifi_details", foreignKeys = [ForeignKey(
  entity = EntryEntity::class, parentColumns = ["id"], childColumns = ["entry_id"],
  onDelete = ForeignKey.CASCADE)])
data class WifiDetailsEntity(
  @PrimaryKey @ColumnInfo(name = "entry_id") val entryId: String,
  val security: WifiSecurity,
  @ColumnInfo(name = "password_enc") val passwordEnc: ByteArray?,
)

@Entity(tableName = "note_details", foreignKeys = [ForeignKey(
  entity = EntryEntity::class, parentColumns = ["id"], childColumns = ["entry_id"],
  onDelete = ForeignKey.CASCADE)])
data class NoteDetailsEntity(
  @PrimaryKey @ColumnInfo(name = "entry_id") val entryId: String,
  @ColumnInfo(name = "content_enc") val contentEnc: ByteArray,
)
```

The entities are `internal` to the SDK. The app never sees them: it receives domain models where secrets are a `SecretRef` that is decrypted on demand.

The generated `equals`/`hashCode` of a `data class` compare `ByteArray` properties by reference, not by content. Entities are never compared with `==` for their encrypted columns; tests compare those columns with `contentEquals`.

Room does not generate the `CHECK`s from §5: they are added in the initial migration with `db.execSQL`, and a test compares the exported schema with the expected one.

## 9. Migrations and versioning

- `exportSchema = true`, with the JSON files in `schemas/` inside the repository.
- Initial schema version: `1`. Every change bumps the version and comes with a `Migration` and its test (`MigrationTestHelper`).
- `fallbackToDestructiveMigration` is forbidden: in a vault, losing data on an update is unacceptable.
- The `ver` byte of each blob (§3) allows changing the algorithm and re-encrypting in the background without touching the schema.

## 10. File location and protection

| File | Path | Protection |
|---|---|---|
| DB | `databases/kyuri_vault.db` (plus `-wal` and `-shm`) | SQLCipher, DB key derived from the VK |
| Keys | `noBackupFilesDir/vault.keys` | Wrapped VK; atomic write (`AtomicFile`); no automatic backup |
| Keys recovery copy | `noBackupFilesDir/vault.keys.prev` | Copy of the previous committed `vault.keys`, written atomically before each write. Same content and protection as `vault.keys` (wrapped VK, MAC); no automatic backup. Deleted together with `vault.keys` on wipe. |
| Pending clipboard clearing | `noBackupFilesDir/clipboard.pending` | Holds only the random clip nonce and the sensitivity flag of the SDK's last copy, so a clearing survives process death. **No secret**: the nonce does not reveal the clip content. Deleted when the clip is cleared or replaced, and on wipe. |
| Manifest | `android:allowBackup="false"` and `dataExtractionRules` that exclude everything | Prevents the DB from leaving via Auto Backup or device-to-device transfer |

## 11. Data layer tests

| Test | Type | Verifies |
|---|---|---|
| The file contains no plaintext | Instrumented | A known name and password are searched in the bytes of `kyuri_vault.db`: they must not appear. |
| The DB does not open with another key | Instrumented | Opening with a different passphrase fails. |
| Field integrity | Unit | Altering one byte of a blob makes decryption fail. |
| AAD | Unit | A blob copied to another entry or column does not decrypt. |
| Unique IV | Unit | Two encryptions of the same value produce different blobs. |
| Wi-Fi `CHECK` | Instrumented | `OPEN` with a password, or `WPA2` without one, are rejected. |
| Cascade | Instrumented | Deleting an entry deletes its detail. |
| Transactionality | Instrumented | If the detail insert fails, no row is left in `entries`. |
| Migrations | Instrumented | Each version migrates to the next without losing data. |
| Validations | Unit | Table of valid and invalid cases per field from §6, including Luhn. |
| PIN derivation | Instrumented | Without the Keystore HMAC key the KEK cannot be obtained; with another PIN the VK does not unwrap. |
| Attempts MAC | Instrumented | Editing `failed_attempts`, `lockout_remaining_ms`, `auto_lock` or `clipboard_timeout` in `vault.keys` triggers the maximum wait and the policy defaults for both settings. |
| MAC mismatch is not `Unrecoverable` | Instrumented | A mismatching MAC with a working Keystore MAC key leaves the vault `Locked` with the maximum wait. |
| MAC key lost | Instrumented | With the attempts MAC key deleted, the state is `Unrecoverable(ATTEMPTS_MAC_UNVERIFIABLE)`; with the PIN key deleted, `Unrecoverable(KEY_INVALIDATED)`. |
| Transient Keystore error | Unit (fake) | A temporary Keystore error keeps the vault `Locked`, returns `VaultError.Storage` and destroys nothing. |
| Settings persistence | Instrumented | `auto_lock` and `clipboard_timeout` survive a restart and are available when the state leaves `Initializing`; editing them outside the SDK triggers the MAC rule above. |
| Atomic write | Instrumented | Killing the process at every step of a `vault.keys` write (new file written, before and after rename) leaves on restart either the previous or the new complete content, never a mix. |
| Recovery copy | Instrumented | With `vault.keys` corrupted (truncated, random bytes, unsupported `format_version`) and `vault.keys.prev` valid, the vault loads from the copy and is `Locked`; with both corrupted, `Unrecoverable(KEYS_FILE_CORRUPTED)`. |
| Counter persisted before verification | Instrumented | Killing the process during a PIN verification leaves the attempt counted; the counter returns to 0 only after a correct PIN. |
| Concurrent attempts | Unit (`runTest`) | Two concurrent wrong unlocks, or a wrong unlock racing a wrong re-authentication, persist a counter of 2. |
| Lockout across reboot | Instrumented | After a reboot 10 s into a 5 min wait (simulated by reloading with the checkpoint and a reset monotonic clock), attempts are still rejected and the remaining wait is at least 4 min 50 s. |
| Lockout across time change | Unit (test clock) | Moving the wall clock forward or back by one day during a wait does not end it earlier than without the change. |
| Raw key interpretation | Instrumented | A database created with the bytes of `x'<hex>'` opens on a separate connection with `PRAGMA key = "x'<hex>'"`. |
| Raw key is not a passphrase | Instrumented | The same 32 key bytes passed as a passphrase do not open the database. |
| Open time | Instrumented | The time to open the database with the raw key is recorded against RNF-18. |
| Database key zeroing | Unit | After lock, the database closes first and then the array that held `x'<hex>'` contains only zeros. |
| Pending clipboard file | Unit | `clipboard.pending` contains the nonce and the flag and no clip content; it is deleted after clearing. |
| Keypad layout | Unit | Each layout is a permutation of digits 0–9, with no duplicates or missing digits. |
| Keypad distribution | Unit | With 100,000 layouts from a fixed seed, each digit falls in each position with a frequency close to 10 %. |
| Reshuffling | Unit | Two consecutive layouts are not identical except with probability 1 in 3,628,800. |
