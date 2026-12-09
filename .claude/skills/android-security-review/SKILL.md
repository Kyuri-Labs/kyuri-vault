---
name: android-security-review
description: OWASP MASVS checklist adapted to Kyuri Vault's :vault-sdk and :app. Use it when reviewing or implementing any task tagged "[crypto review]" (keys, Keystore, PIN, KDF, encryption, attempt counter, backup, wipe) — mandatory there — and when reviewing changes to the manifest, clipboard, logging, R8 or secret-holding types. Not for UI layout or styling reviews.
---

# Android security review (MASVS, adapted to Kyuri Vault)

Mandatory for every task tagged `[crypto review]`. The orchestrator runs it line by line on the diff; the implementer runs it on its own diff before reporting. Report each item as **OK**, **N/A** (with reason) or **FAIL** (with path:line and fix).

Normative sources: `openspec/specs/`, `docs/architecture/oss-local-database.md` (key hierarchy, `vault.keys`, blob format) and `docs/architecture/oss-sdk-api.md`. Closed decisions in `CLAUDE.md` are not reopened in a review; if a fix needs that, stop and escalate to the user.

## MASVS-STORAGE

- [ ] No secret (PIN, VK, KEK, DB key, field key, decrypted field, export password) is written to `SharedPreferences`, DataStore, plaintext files, the clipboard history or logs.
- [ ] `vault.keys` lives in `noBackupFilesDir` and is written atomically (temporary file + `fsync` + rename, e.g. `AtomicFile`): a process death never leaves it half-written.
- [ ] The database opens only through SQLCipher with the HKDF-derived DB key; `PRAGMA secure_delete = ON` and `foreign_keys = ON` are set.
- [ ] Export writes to a temporary file and moves it only after the last byte is written; cancellation and failure delete the temporary file.
- [ ] `allowBackup="false"` and the data extraction rules still exclude every domain (merged manifest).
- [ ] Clipboard: secret and generated clips are flagged with `ClipDescription.EXTRA_IS_SENSITIVE` (the `"android.content.extra.IS_SENSITIVE"` string below API 33) and carry the `kyuri-vault` label plus a random `com.kyuri.vault.CLIP_ID` nonce; only the latest copy is tracked. With window focus, clearing (timeout or lock) compares the nonce and only touches the SDK's own clip. Without focus (`getPrimaryClipDescription()` returns null), the SDK clears blindly **only** a sensitive clip whose timer is still running; any other pending clip waits for the next focus (`ON_RESUME`, `onUserInteraction()`). The pending marker in `noBackupFilesDir/clipboard.pending` holds no secret and survives process death.

## MASVS-CRYPTO

- [ ] Only platform `javax.crypto`, Android Keystore, argon2kt and SQLCipher. No custom primitives, no third-party crypto libraries.
- [ ] AES-256-GCM with a fresh 96-bit IV from `SecureRandom` on **every** encryption, including edits; IV never derived from data or a counter that can repeat.
- [ ] AAD is exactly `entry_id ‖ ":" ‖ column_name ‖ ":" ‖ ver`; decryption failure maps to `VaultError.IntegrityFailure` and exposes no partial plaintext.
- [ ] Argon2id parameters come from `vault.keys` (never below 64 MiB / 3 / 1); export uses `exportKdf`; salts are 16 random bytes.
- [ ] HKDF info strings match the document (`kyuri/kek-pin/v1`, `kyuri/db/v1`, `kyuri/field/v1`, `kyuri/device/v1`).
- [ ] MAC comparisons use constant-time comparison (`MessageDigest.isEqual`).
- [ ] Test vectors come from NIST, Wycheproof or RFCs, never from the implementation under test.

## MASVS-AUTH

- [ ] The PIN is never the only input to the KEK: the Keystore HMAC `device_secret` is always mixed in.
- [ ] The attempt counter is incremented and persisted **before** the PIN is verified, and reset only after a successful verification (killing the process mid-attempt never yields a free attempt).
- [ ] Unlock, PIN re-authentication, PIN change and every counter read-modify-write run under the same `Mutex`.
- [ ] Lockout uses the monotonic clock while the process lives and the persisted state across restarts; a clock rollback never shortens a wait; a bad `attempts_mac` applies the maximum wait.
- [ ] `AuthToken`s are single-use (atomic consume), purpose-bound and expire after `authTokenTtl`; every operation that needs one checks it inside the SDK.
- [ ] Biometric key: non-exportable, `setUserAuthenticationParameters(0, BIOMETRIC_STRONG)`, `setInvalidatedByBiometricEnrollment(true)`, StrongBox when available; `KeyPermanentlyInvalidatedException` deletes the wrapped VK and sets `biometricInvalidated`.
- [ ] Locking zeroes the VK and derived keys, closes open `RevealedSecret`/`PinInput` and cancels session-scoped work.

## MASVS-PLATFORM

- [ ] `FLAG_SECURE` on every window, including dialogs, bottom sheets and popups (Compose `securePolicy` left as `Inherit` or `SecureOn`).
- [ ] Secret text fields disable suggestions and personalized learning (`KeyboardOptions(autoCorrectEnabled = false, keyboardType = Password)` and `IME_FLAG_NO_PERSONALIZED_LEARNING`); masked secrets are announced as "oculto" ("hidden").
- [ ] No exported component other than the launcher activity; no `PendingIntent` without `FLAG_IMMUTABLE`.
- [ ] Merged manifest has no `android.permission.INTERNET` (`checkNoInternetPermission`).

## MASVS-CODE

- [ ] Secrets are `ByteArray`/`CharArray`, zeroed in `finally` (also on cancellation); never `String`, never `String(chars)`, never `toByteArray()` on a `String` holding a secret. UTF-8 encoding of a `CharArray` uses `CharsetEncoder` over a `CharBuffer` and zeroes the intermediate buffers.
- [ ] Secret-holding types (`SecretValue`, `PinInput`, `AuthToken`, `RevealedSecret`, `BackupPreview`, drafts) override `toString()` with no content, and are not `data class`es whose generated `toString`/`copy` could expose or alias a buffer.
- [ ] No `Log`, `println`, `printStackTrace` or `Timber` in `:vault-sdk`; exception messages and `VaultError` values carry no secret, path with user data or key material.
- [ ] Public API: no `ByteArray`, `SecretKey`, `Cipher`, Room entity or internal type in any public signature (`checkKotlinAbi` dump reviewed).
- [ ] `CancellationException` is rethrown, never mapped to `VaultResult`.
- [ ] Dependencies: no new crypto, DB or network dependency in `:app` (`checkForbiddenDependencies`); new SDK dependencies justified in the design.

## MASVS-RESILIENCE

- [ ] Release builds: R8 minify and shrink enabled; SDK ships `consumer-rules.pro` with the keep rules argon2kt and SQLCipher need (JNI), nothing broader.
- [ ] `-assumenosideeffects` strips `android.util.Log` calls in the app's release build (RNF-08).
- [ ] `android:debuggable` is false in release.
- [ ] The accepted risk (rooted device extracting `device_secret` once) is not silently widened: nothing new makes `device_secret` or the VK obtainable without the PIN.

## How to report

```
android-security-review — <change id / task id>
STORAGE    OK | N/A (...) | FAIL path:line — problem — fix
CRYPTO     ...
AUTH       ...
PLATFORM   ...
CODE       ...
RESILIENCE ...
Verdict: approve | changes required
```
