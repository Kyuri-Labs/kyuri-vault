# Proposal

## Why

Every later change (create and unlock in change 3, entries and screens in change 4, backup in change 5) needs the same cryptographic base: the key hierarchy of `oss-local-database.md` §2, the field format of §3, the SQLCipher raw key of §2.2 and the public types that carry secrets and errors across the boundary. Building and proving that base first, against official test vectors and on a minified release build, keeps the first security-critical code small, reviewable line by line, and free of feature logic. It is also the point where native code (argon2kt, SQLCipher) enters the project, so R8 keep rules and a coverage gate start here (`oss-tech-stack.md` §10).

## What Changes

- **New capability `vault-crypto`** (internal to `:vault-sdk`; no public entry point yet):
  - Argon2id derivation of the PIN with the policy's `KdfParams`, one derivation at a time, never with lowered parameters; allocation failure maps to `VaultError.InsufficientMemory`.
  - Device secret from the non-exportable Keystore HMAC key `kyuri_vault_pin_v1` (StrongBox when available), usable only while the device is unlocked.
  - HKDF-SHA256 with fixed domain-separation labels: `kyuri/kek-pin/v1`, `kyuri/db/v1`, `kyuri/field/v1`.
  - KEK from the PIN secret and the device secret; random 256-bit Vault Key, wrapped and unwrapped with the KEK; a holder that zeroes it.
  - Field encryption in the `ver ‖ IV ‖ ciphertext ‖ tag` format (AES-256-GCM, random IV per write, AAD `entry_id:column:ver`); any tag, AAD or version mismatch is an integrity failure.
  - SQLCipher database key passed as the raw key `x'<hex>'`, with instrumented proof that it is interpreted as raw and not as a passphrase (design D11 of `engineering-standards-alignment`). No Room and no schema.
  - A new random 96-bit IV for every AES-GCM encryption, never supplied by a caller.
  - Every primitive is checked against official vectors (Argon2 reference implementation, RFC 5869, NIST CAVP and Wycheproof AES-GCM); no expected value is produced by the code under test. Argon2id with the project parameters is also cross-checked against Bouncy Castle, a test-only dependency.
- **Public API (`sdk-boundary`, `security-settings`; `SecretValue` implements the existing `secrets-and-clipboard` requirements without changing them):**
  - `VaultResult` and `VaultError` with every error of `oss-sdk-api.md` §3.10 whose payload type already exists, including `InsufficientMemory` and `InvalidState` (closes the RNF-12 gap "typed results"). `AuthRequired`, `WeakPin`, `Validation` and `ExportPassword` arrive with their payload types in changes 3 to 5.
  - `SecretValue` (thread-safe close, `useChars` not `inline`, safe `toString()`).
  - `SecurityPolicy`, `KdfParams`, `AutoLockTimeout`, `ClipboardTimeout` with `MINIMUMS` validation.
  - `VaultConfig` (policy and database name, no clock) and `KyuriVault.create(context, config)`: a second call with a different configuration throws `IllegalStateException`.
  - **BREAKING (source and binary):** `KyuriVault.create(context)` becomes `create(context, config = VaultConfig())`. The app's call site compiles unchanged; the `.api` dump changes.
- **Release build and quality gates (`quality-gates`):**
  - R8 (`isMinifyEnabled`, `isShrinkResources`) in the `:app` release build; `:vault-sdk` ships `consumer-rules.pro` with the argon2kt and SQLCipher JNI keep rules and strips `android.util.Log` with `-assumenosideeffects`.
  - CI builds `assembleRelease`, and the `instrumented` job retries once when the emulator fails before any test starts.
  - An instrumented test runs Argon2id, AES-GCM and the SQLCipher open, native calls included, on R8-minified SDK code. The test build may keep only test classes, so the test proves that `consumer-rules.pro` alone is enough.
  - Coverage gate: at least 80 % of `:vault-sdk` lines (RNF-15).
  - The `r8-analyzer` skill is installed for reviewing keep rules.
- The full release smoke test (create, unlock, read an entry on the minified app) is added as a task to change 3 (create and unlock) and extended in change 4 (read an entry).

## Capabilities

### New Capabilities
- `vault-crypto`: key hierarchy, key derivation, Keystore device secret, Vault Key wrapping, field encryption format and SQLCipher key form, with their test-vector obligations.

### Modified Capabilities
- `sdk-boundary`: typed results for every fallible operation (RNF-12 gap); `create` with a `VaultConfig` that cannot be changed after the first call; no crypto or library types in public signatures.
- `security-settings`: `SecurityPolicy` minimums cover the KDF parameters (memory, iterations, parallelism) of the PIN and the export.
- `quality-gates`: R8 release build in CI, minified instrumented test that proves the SDK consumer rules, and the SDK coverage gate.

## Impact

- **Code:** a new test-only module `:vault-sdk-r8test` for the minified test; `:vault-sdk` (`internal/crypto`, `internal/keystore`, `internal/keys`, `internal/storage/SqlCipherFactory`, public `VaultResult`, `VaultError`, `SecretValue`, `SecurityPolicy` and related types, `VaultConfig`), `vault-sdk/consumer-rules.pro`, `:app` release build type, `build-logic` (coverage, minified test setup), `.github/workflows/ci.yml`.
- **Dependencies (SDK only):** `com.lambdapioneer.argon2kt:argon2kt`, `net.zetetic:sqlcipher-android`, `androidx.sqlite:sqlite`; the coverage tool chosen in design. The app gains none: `checkForbiddenDependencies` still passes.
- **Public API:** yes. New types listed above and the `create` signature; `oss-sdk-api.md` "Implementation status" and the `.api` dump are updated in this change.
- **Closed decisions:** none changed. Argon2id stays at 64 MiB, 3 iterations, p = 1 for the PIN; the hierarchy PIN → Argon2id + Keystore HMAC → KEK → VK → HKDF is implemented as documented.
- **Out of scope:**
  - `vault.keys`, the attempt counter and its MAC key, lockout, unlock, creation flow and biometric unlock (change 3). The biometric wrap key is not created here.
  - Room, the schema, DAOs and entries (change 4).
  - Backup format and export KDF use (change 5); only `KdfParams.EXPORT_DEFAULT` and its minimums are defined.
  - The full release smoke test (changes 3 and 4).
  - Release signing, SBOM and dependency verification (`oss-tech-stack.md` §10).
- **Requirements:** RF-01 (key material for creation), RNF-01, RNF-02, RNF-04, RNF-08, RNF-12, RNF-13, RNF-15, RNF-16; HU-01 and HU-04 (SDK tasks: key derivation and Vault Key), HU-08 to HU-14 (SDK task: field encryption).
- **Risks needing confirmation in design:** the exact AGP 9 mechanism for a minified test, the argon2kt API for out-of-memory and buffer wiping, and whether StrongBox HMAC keys are available on the CI emulators.
