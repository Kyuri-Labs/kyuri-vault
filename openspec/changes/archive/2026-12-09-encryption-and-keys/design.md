# Design

## Context

See `proposal.md`. The SDK today has the concurrency foundation of `engineering-standards-alignment`: `VaultDispatchers`, `VaultClock`, `VaultStateMachine`, `VaultInstanceHolder`, and `VaultState.Initializing`/`NotCreated`. It has no cryptographic code, no native library and no release minification.

This change builds the cryptographic base as internal components with no public entry point that uses them yet. Change 3 wires them into creation and unlock. Binding decisions inherited from `engineering-standards-alignment`:
- D8: one key derivation at a time, never lowered parameters, typed out-of-memory error.
- D10: `SecretValue` with a read-write lock, idempotent close, non-`inline` `useChars`.
- D11: SQLCipher raw key built without a `String`, held for the session, zeroed after close.

Facts checked for this design (sources in the research notes of the change discussion, December 2026):
- **argon2kt 1.6.0** is the latest release.
  - `hash(mode, password, salt, tCostInIterations, mCostInKibibyte, parallelism, hashLengthInBytes, version)`; no secret and no associated-data parameters.
  - The `ByteBuffer` overload requires direct buffers. Native errors are thrown as `Argon2Exception` (a `RuntimeException`) with codes; memory failure is `ARGON2_MEMORY_ALLOCATION_ERROR (-22)` or `ARGON2JNI_MALLOC_FAILED (1003)`.
  - The AAR ships no ProGuard rules; its JNI classes are protected by `@androidx.annotation.Keep`, whose rules come from `androidx.annotation`.
- **sqlcipher-android 4.21.0** is the latest on Maven Central. Its AAR ships consumer rules that keep `net.zetetic.database.**` and native methods. It depends on `androidx.sqlite:sqlite` 2.7.0.
- **AGP:** the library build-type DSL `androidTest { enableMinification = true }` exists since AGP 8.3.1 (incubating). When a library minifies its own androidTest, the library's classes are only a reference library for R8: they are neither shrunk nor obfuscated, and the library's own consumer rules are not applied. When a **separate** module minifies its androidTest and depends on the library, the library and its dependencies are merged, shrunk and obfuscated together with the test classes, with their consumer rules applied, exactly as in an app.

## Goals / Non-Goals

**Goals:**
- Internal components:
  - `crypto`: `Argon2Kdf`, `Hkdf`, `AesGcm`, `FieldCipher`, `VaultKeyWrapper`, `KeyHierarchy`;
  - `keystore`: `DeviceSecretKey`;
  - `keys`: `VaultKeyHolder`;
  - `storage`: `SqlCipherFactory` and `RawDatabaseKey`.
- Public types:
  - `VaultResult` and `VaultError`;
  - `SecretValue`;
  - `SecurityPolicy` and related types;
  - `VaultConfig`, and `create(context, config)`.
- R8 on the `:app` release build, `:vault-sdk` consumer rules, a minified proof module, and a JaCoCo coverage gate.

**Non-Goals:**
- `vault.keys`, the attempts MAC key, lockout, unlock and creation flows, and the biometric wrap key (change 3).
- Room and the schema (change 4).
- The backup format (change 5).
- The full release smoke test (changes 3 and 4).

## Decisions

### D1. Minified proof in a separate test-only module
- New Android library module `:vault-sdk-r8test`, with no `main` sources.
  - Its `debug` build type sets `androidTest { enableMinification = true }` and `testProguardFiles("r8-test-rules.pro")`.
  - It depends on `androidTestImplementation(project(":vault-sdk"))`.
- `r8-test-rules.pro` may only contain rules for the test classes and for the test frameworks:
  - `@RunWith` classes;
  - `androidx.test` and JUnit;
  - `-keepattributes *Annotation*`;
  - the `-dontwarn` lines they need.

  A checked-in comment states the rule. Task 4.5 adds a review check: every `-keep` names `com.kyuri.vault.r8test.**`, `org.junit.**` or `androidx.test.**`.
- **Reaching SDK internals from the test module.** The test calls `internal` SDK code (`Argon2Kdf`, `AesGcm`, `SqlCipherFactory`) through the Kotlin compiler's friend-module mechanism:
  - `-Xfriend-paths` points at the `:vault-sdk` debug classes for the androidTest compilation of `:vault-sdk-r8test`.
  - Kotlin compiles internal calls with the mangled names, and R8 then renames caller and callee consistently in one APK.
  - Task 4.1 is a spike that must prove this compiles and runs on AGP 9.5.1. If it fails, the change stops and returns to the orchestrator, with no workaround in the public API.
- **Spike result (task 4.1, AGP 9.5.1, API 30):** the setup works, with four findings that the implementation keeps:
  - `-Xfriend-paths` must point at the exact compile-classpath entry of the SDK: `vault-sdk/build/intermediates/compile_library_classes_jar/debug/bundleLibCompileToJarDebug/classes.jar`. The Kotlin classes directory is rejected. This is an AGP-internal path; an AGP update that moves it breaks compilation of the test module loudly, never silently.
  - R8 obfuscates only a non-debuggable variant, so the test module's `debug` build type sets `isDebuggable = false` through the internal `com.android.build.gradle.internal.dsl.BuildType`. The library DSL does not expose it. This is accepted for a test-only module.
  - R8 rewrites `Class.forName` with a constant string, so the test builds the class name at runtime.
  - The module disables `checkKotlinAbi` (it has no public API) and uses the SDK detekt layer, because it imports SDK internals by design.
- **Negative control (task 4.3, orchestrator review 4.6):** with every keep rule removed from the SDK's `consumer-rules.pro`, the minified tests still pass. argon2kt is protected by its `@androidx.annotation.Keep` annotations and SQLCipher by the `proguard.txt` its AAR ships. So the test proves that no app or test rule is needed (consumer rules in the AARs suffice), not that each SDK rule is necessary today. The SDK rules stay as deliberate, commented duplicates, so the SDK does not depend on a dependency keeping its own rules or annotations; no rule exists only to make the test pass. If a dependency update drops its protection, the minified test is the guard that fails.
- **Self-checks of the test:**
  - It asserts that `Class.forName("com.kyuri.vault.internal.crypto.Argon2Kdf")` throws `ClassNotFoundException`, which proves the SDK was obfuscated.
  - It runs Argon2id (reference vector, 256 KiB case), AES-256-GCM (one NIST vector) and opens a SQLCipher database with a raw key, writes a row and reads it back.
  - The CI `instrumented` job runs it with `connectedDebugAndroidTest`, so on both API levels.
- *Alternative:* minify `:vault-sdk`'s own androidTest. Rejected: R8 would treat the SDK as a reference library and ignore its consumer rules, so the test would prove nothing.
- *Alternative:* a minified build type in `:app` with a test-only entry point. Rejected for three reasons:
  - The app's androidTest APK is built with `-keep class * {*;}` and only `-applymapping`.
  - SDK code used only by tests would need extra keep rules in the app.
  - The app's own ProGuard files would blur the proof.

### D2. Release build and consumer rules
- `:app` release: `isMinifyEnabled = true`, `isShrinkResources = true`, `proguard-android-optimize.txt` plus an app `proguard-rules.pro` with no SDK, argon2kt or SQLCipher rules.
- `vault-sdk/consumer-rules.pro`, owned by the SDK:
  - explicit keeps for the argon2kt JNI surface (`Argon2Jni` native methods and `ByteBufferTarget` with its `byteBuffer` field), so the SDK does not depend on `androidx.annotation` rules reaching the app;
  - `-assumenosideeffects class android.util.Log { v, d, i, w, e, wtf, println, isLoggable }`;
  - SQLCipher JNI keeps that mirror the rules its AAR ships (`net.zetetic.database.**` classes and native methods), so the SDK stays correct if a future SQLCipher release drops them;
  - every rule carries a comment saying which native or reflective access needs it and where that access is (for example, `ByteBufferTarget.byteBuffer` read by `GetFieldID` in `Argon2Jni.cpp`), and that duplicates of library rules are deliberate.
- CI `build` job: `assembleDebug assembleRelease` (release left unsigned; signing is change 5).
- CI `instrumented` job: the test step creates a marker file as the first command of its script. If the step fails and the marker does not exist (the emulator failed before any test started), a second, identical step runs once. A failure after the marker exists is not retried, so flaky tests stay visible.
- The `r8-analyzer` skill is installed in `.claude/skills/` from the same official source as `anr-audit-and-fix`, and is used in the review of task 4.6.

### D3. Key hierarchy construction
| Value | Construction |
|---|---|
| `salt` | 16 bytes from `SecureRandom`, one per vault (stored in `vault.keys` by change 3) |
| `pin_secret` | Argon2id v0x13 over the PIN as ASCII digit bytes, `salt`, policy `kdf`, 32 bytes |
| `device_secret` | Keystore HMAC-SHA256 (`kyuri_vault_pin_v1`) over `salt ‖ "kyuri/device/v1"` |
| `KEK` | HKDF-SHA256(IKM = `pin_secret ‖ device_secret`, salt = `salt`, info = `"kyuri/kek-pin/v1"`, L = 32) |
| `VK` | 32 bytes from `SecureRandom` |
| wrapped VK | `0x01 ‖ IV(12) ‖ AES-256-GCM_KEK(VK, AAD = "kyuri/vk-wrap/v1") ‖ tag(16)`, 61 bytes |
| DB key | HKDF-SHA256(IKM = VK, salt = empty, info = `"kyuri/db/v1"`, L = 32) |
| Field key | HKDF-SHA256(IKM = VK, salt = empty, info = `"kyuri/field/v1"`, L = 32) |

- Both secrets enter the KEK derivation, so neither the PIN alone nor the Keystore key alone produces the KEK.
- HKDF is RFC 5869 extract-and-expand over `javax.crypto.Mac("HmacSHA256")`. It is implemented in the SDK, about 30 lines, and tested with the RFC vectors. No third-party library.
- *Alternative:* wrap the VK with the Keystore key directly. Rejected: the PIN would then not be bound to the VK.

### D4. Argon2id runner
- `Argon2Kdf` calls the `ByteBuffer` overload with direct buffers that the SDK allocates and zeroes in `finally`, together with the returned hash buffer. The PIN arrives as a `CharArray` and is encoded into the direct buffer without a `String`.
- A process-wide `Semaphore(1)` (D8 of `engineering-standards-alignment`) wraps the call. The call runs on `dispatchers.default` and is not interruptible:
  - `ensureActive()` runs before and after it;
  - a result that finishes after cancellation is zeroed and the `CancellationException` is rethrown.
- Error mapping, applied only around the call:
  - `Argon2Exception` with code `-22` or `1003`, and `OutOfMemoryError` from `ByteBuffer.allocateDirect`, map to `VaultError.InsufficientMemory`;
  - any other `Argon2Exception` is a programming error and propagates.
- Parameters always come from the validated `SecurityPolicy`. No code path lowers them.

### D5. Keystore device secret
- `DeviceSecretKey.create()`: `KeyGenParameterSpec(kyuri_vault_pin_v1, PURPOSE_SIGN)`, `KeyProperties.KEY_ALGORITHM_HMAC_SHA256`, no user authentication, `setUnlockedDeviceRequired(true)` (D12). It tries `setIsStrongBoxBacked(true)` first and retries without it on `StrongBoxUnavailableException`.
- `compute(salt)` runs on `dispatchers.io`.
- A missing key, or a `KeyPermanentlyInvalidatedException`, maps to `VaultError.KeyInvalidated`. A refusal because the device is locked (`UserNotAuthenticatedException` or the `KeyStoreException` the platform raises for a locked device) maps to `VaultError.Locked`, which change 3 shows as "locked" without counting an attempt. Other `KeyStoreException`/`ProviderException`s map to `VaultError.Storage(IO)`, which change 3 treats as transient.
- `delete()` removes the alias; it is used by tests now and by creation rollback in change 3.
- In this change only the tests and `KeyHierarchy` call these functions; nothing in the public API reaches them.

### D6. Field encryption and integrity errors
- `AesGcm` is a thin wrapper over `Cipher("AES/GCM/NoPadding")` with a 128-bit tag. `AEADBadTagException` maps to `VaultError.IntegrityFailure`.
- `FieldCipher.encrypt(entryId, column, plaintext: ByteArray)` and `decrypt(...)` implement the `0x01 ‖ IV ‖ ct ‖ tag` format; a blob shorter than 29 bytes or with an unknown version fails before decryption.
- Intermediate plaintext arrays are zeroed by the caller (change 4) under the ownership rules of `oss-sdk-api.md` §1.
- **Residual risk, accepted and documented:** `SecretKeySpec` copies key bytes, and on Android its `destroy()` is not supported. Keys are wrapped in `SecretKeySpec` only for the duration of one operation, and the source arrays are zeroed. The copy inside the provider cannot be cleared from the SDK.

### D7. Vault Key holder
- `VaultKeyHolder` owns one 32-byte array behind an `AtomicReference`. `use { }` lends it to a block, and `release()` zeroes it and swaps in a released marker.
- `use` after release throws `IllegalStateException`, and `release()` is idempotent.
- Change 3 makes it session-scoped (D7 of `engineering-standards-alignment`).

### D8. SQLCipher raw key
- `RawDatabaseKey.from(dbKey: ByteArray): ByteArray` writes `x'`, 64 lowercase hexadecimal digits from a lookup table, and `'`, 67 bytes in total, into a new array; it then zeroes `dbKey`.
- `SqlCipherFactory`:
  - calls `System.loadLibrary("sqlcipher")` once;
  - builds `SupportOpenHelperFactory(rawKey)`;
  - keeps `rawKey` while the database is open, and zeroes it after `close()` returns.
- Opening with a wrong key maps the SQLCipher `SQLiteException` to `VaultError.Storage(DATABASE)`.
- The instrumented tests of `vault-crypto` "Database key form" use a plain `SupportSQLiteOpenHelper` with a one-table schema created by the test. Room arrives in change 4.

### D9. Public types
- `SecretValue` follows D10 of `engineering-standards-alignment`:
  - a `ReentrantReadWriteLock`;
  - `useChars` takes the read lock and `close()` takes the write lock;
  - a `closed` flag; `toString()` returns `"SecretValue(***)"`;
  - `wrap(chars)` copies and zeroes the source.
- `VaultError` includes now every catalog entry whose payload type exists: `Locked`, `AlreadyCreated`, `AuthTokenInvalid`, `PinMismatch`, `UnrecoverableNotAcknowledged`, `NotFound`, `KeyInvalidated`, `IntegrityFailure`, `Storage(StorageProblem)`, `BackupWrongPassword`, `BackupCorrupted`, `BackupUnsupportedVersion`, `ConfirmationMismatch`, `InsufficientMemory` and `InvalidState`. `AuthRequired`, `WeakPin`, `Validation` and `ExportPassword` arrive with their payload types; adding a subtype to a sealed type is accepted before 1.0.
- `SecurityPolicy`, `KdfParams`, `AutoLockTimeout`, `ClipboardTimeout`: `data class`/`enum` as in the catalog, with validation in `init` following the tables of the `security-settings` delta. The `IllegalArgumentException` message names only the field.
- `VaultConfig(policy, databaseName)` is a `data class`. Its equality is structural over the public fields: `SecurityPolicy` and `KdfParams` are `data class`es and `lockoutSchedule` is a `List`, so `equals` and `hashCode` compare every value. No field may be an array or a type with identity equality; a unit test fails if one is added. The KDoc of `create` and of `VaultConfig` states that a different configuration throws `IllegalStateException` as a programming error, not a recoverable failure:
  - `KyuriVault.create(context, config = VaultConfig())` passes the config to `VaultInstanceHolder`, which stores it with the instance;
  - a later call compares with `==` and throws `IllegalStateException("KyuriVault already created with a different VaultConfig")`.

### D10. Coverage gate
- JaCoCo through AGP: `enableUnitTestCoverage` and `enableAndroidTestCoverage` on the `:vault-sdk` debug build type.
- A `kyuri.coverage` convention adds:
  - `vaultSdkCoverageReport`, which merges the unit `.exec` and connected `.ec` data;
  - `vaultSdkCoverageVerification`, with a `LINE` `COVEREDRATIO` minimum of `0.80`, excluding `R`, `BuildConfig` and `*$WhenMappings`.
- The checks run in the `instrumented` job on API 36 only:
  1. `:vault-sdk:testDebugUnitTest`;
  2. `connectedDebugAndroidTest`;
  3. `vaultSdkCoverageVerification`.

  The API 30 entry runs tests only.
- README documents the local command (device required). `verifyLocal` stays non-instrumented, so it does not run the gate.
- *Alternative:* Kover. Rejected: it does not merge Android instrumented coverage. Crypto code that needs the Keystore, argon2kt or SQLCipher can only be covered on a device.

### D11. Test vectors
- **Argon2id** (instrumented, native): `test.c` of `P-H-C/phc-winner-argon2`, version 0x13, `password`/`somesalt`, t = 2, p = 1, 32 bytes, with m = 65 536 KiB and m = 256 KiB. The expected tags are literals with a source comment.
- **HKDF-SHA256** (unit): RFC 5869 Appendix A, cases 1 to 3.
- **AES-256-GCM** (unit):
  - Wycheproof `testvectors_v1/aes_gcm_test.json`, using the groups with a 256-bit key, 96-bit IV and 128-bit tag, valid and invalid cases;
  - NIST CAVP `gcmEncryptExtIV256.rsp`, using the 96-bit IV and 128-bit tag sets.

  Both files are vendored under `vault-sdk/src/test/resources/vectors/`, unmodified, with a `SOURCES.md` that records the URL, commit or date, and SHA-256 of each file. A unit test checks the checksums.
- **Cross-check with Bouncy Castle** (instrumented): `org.bouncycastle:bcprov-jdk18on`, declared only as `androidTestImplementation` of `:vault-sdk` and never `implementation`. `Argon2BytesGenerator` (Argon2id, version 0x13) runs with the project parameters (65 536 KiB, 3 iterations, p = 1, 16-byte salt, 32-byte output) over 8 fixed PINs and salts, and its output must equal the output of `Argon2Kdf`. It is a second implementation, not a source of truth: the reference vectors stay the primary check.
  - `checkForbiddenDependencies` still covers `:app`; a new assertion in the dependency check fails if Bouncy Castle appears in any non-test configuration of `:vault-sdk`.
- **IV uniqueness** (unit): 100 000 encryptions with one key give 100 000 distinct 12-byte IVs. The test also checks that the encryption interface takes no IV, and that a rewrite of the same value gets a new IV.
- No expected value is computed with SDK code.

### D12. Device-secret key usable only while the device is unlocked
- **Decision:** create `kyuri_vault_pin_v1` with `setUnlockedDeviceRequired(true)` (API 28+, so on every supported level).
- **Why:**
  - Every legitimate use of the device secret happens while the user is at an unlocked device: creation, unlock, re-authentication and PIN change.
  - With the flag, a process that keeps running while the phone is locked cannot use the Keystore to compute device secrets, for example malware in the app's process or an attacker who grabs a locked phone with the app still alive. That narrows the "hooked app" risk of `oss-local-database.md` §2 to the time the phone is unlocked.
- **Impact:**
  - The vault cannot be unlocked while the device is locked. The app is never in the foreground on a locked device, so no flow is lost.
  - On a device without a secure lock screen the flag has no effect: there is no locked state. The key still works, and the protection does not exist there. This is documented, and the Security screen already recommends a screen lock (RF-22).
  - The key is not affected by biometric enrollment changes; only the biometric wrap key of change 3 is.
- **Alternatives:**
  - Leave it off: simpler, but a locked phone with a live process could still feed PIN guesses through the Keystore. Rejected.
  - `setUserAuthenticationRequired(true)`: it would demand a device credential or biometric on every PIN entry, against the closed decision "unlock with a 6-digit PIN" and the "no user authentication" rule of §2. Rejected.
- **Tests** (instrumented, task 2.5):
  - Key generation with the flag succeeds and the HMAC works on an unlocked emulator without a lock screen, on API 30 and 36.
  - Locked-device test:
    1. `UiAutomation.executeShellCommand("locksettings set-pin 1111")` sets a PIN;
    2. `KEYCODE_SLEEP` locks the screen;
    3. `compute` must then return `VaultError.Locked` and no secret;
    4. the test wakes and unlocks with `KEYCODE_WAKEUP`, `wm dismiss-keyguard` and `input text 1111`, then clears the PIN in `@After` with `locksettings clear --old 1111`.
  - If the emulator cannot be locked from the test on an API level, the test is skipped there with `assumeTrue` and a message, and the implementer reports it; it is not replaced by a mock.
  - The flag is also read back from `KeyInfo.isUnlockedDeviceRequired()`, but only where that method exists: it was added in API 36.1 (`api-versions.xml`), so the check is guarded by `SDK_INT_FULL >= VERSION_CODES_FULL.BAKLAVA_1`. Below 36.1 the locked-device test above is the proof. The first CI run on API 36.0 failed with `NoSuchMethodError` because the guard was API 31; lint had not seen it because it skipped test sources.
- **Lint on test sources:** the library convention sets `lint { checkTestSources = true }`, so `NewApi` and the other checks cover unit and instrumented test code of `:vault-sdk` and `:vault-sdk-r8test`. It reports the API 36.1 call above as an error. Enabling it also flagged `Thread.onSpinWait()` (API 33) in two JVM unit tests, replaced by `Thread.yield()` with the same waiting behavior.

## Risks / Trade-offs

- [The friend-paths mechanism may not work with AGP 9 Android compilations] → Spike task 4.1 gates the minified test. If it fails, the change stops and returns to the orchestrator.
- [`androidTest.enableMinification` is incubating] → Pinned AGP version; the minified test fails loudly if the DSL changes behavior.
- [Key copies in `SecretKeySpec` and the provider cannot be zeroed] → Short-lived key specs and zeroed source arrays. The residual risk is documented in `oss-local-database.md` §2.
- [argon2kt is a single-maintainer library last released in 2024] → It is MIT, small and pinned. The reference vectors and the minified test detect any regression on update.
- [Emulators have no StrongBox, and their Keystore may be software-backed] → Tests assert the hardware security level only when the device reports secure hardware; non-exportability is asserted everywhere.
- [Coverage needs a device] → The gate runs in CI on API 36. Locally it is a documented command with a device; `verifyLocal` does not include it.
- [The 64 MiB Argon2id vector takes about 1 s on an emulator] → Acceptable for instrumented tests; the Bouncy Castle cross-check (pure Java) may take several seconds per case, so it uses 8 cases.
- [Locking the emulator from a test may be unreliable] → The locked-device test skips with a reported reason rather than passing silently.
- [The emulator retry could hide a broken emulator setup] → Only one retry, only before tests start, and the retry is visible in the job log.

## Migration Plan

There are no users or data. `KyuriVault.create(context)` keeps compiling through the default `config` argument; the `.api` dump changes. Rollback is reverting the branch.

## Open Questions

None blocking. Task 4.1 resolves the friend-paths feasibility before the minified test is written.
