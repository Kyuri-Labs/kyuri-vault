## Context

Change `encryption-and-keys` left internal, tested building blocks:
- `Argon2Kdf`, `Hkdf`, `AesGcm`, `VaultKeyWrapper`, `KeyHierarchy`;
- `DeviceSecretKey` (`kyuri_vault_pin_v1`, `setUnlockedDeviceRequired`);
- `VaultKeyHolder`, `SqlCipherFactory`.

It also left the public result types and `SecurityPolicy`. `DefaultKyuriVault.initialize()` only distinguishes "no files" (`NotCreated`) from "files exist", where the state stays `Initializing`. The app has a single `MainActivity` with `FLAG_SECURE` and a placeholder.

Binding inputs:
- `pin-and-unlock` spec: creation, trivial PIN, keypad, unlock, lockout, wipe, lock, state machine, initialization, unrecoverable, durable key file, monotonic lockout, interaction tracking, background check.
- `oss-local-database.md` §2.1: `vault.keys` fields, `AtomicFile` plus `vault.keys.prev`, wipe order, lockout timing, state table.
- `oss-sdk-api.md` §3.1, §3.3, §3.4: public types.
- `engineering-standards-alignment` design D7: session epoch and session scope; lock is synchronous.
- `sdk-concurrency` spec.

The user decided the scope:
- SDK first and app second;
- biometrics out;
- wipe-at-10 as an SDK mechanism only;
- auto/manual lock and `Unrecoverable` included;
- navigation decided here;
- the minified smoke test drives the real UI.

Versions checked on Google Maven on 2026-12-09, re-verified by task 1.1:
- `androidx.navigation3` 1.2.2 is the latest stable (1.3.0 is alpha);
- `lifecycle-viewmodel-navigation3` and `lifecycle-process` 2.11.1 match the catalog's lifecycle 2.11.1;
- `navigation-compose` 2.10.2;
- `androidx.hilt:hilt-lifecycle-viewmodel-compose` 1.4.0.

## Goals / Non-Goals

**Goals:**
- Create, unlock, lock and lockout working end to end on the device, with the security properties of the spec. In particular, the attempt is counted before verification, the wait is monotonic and MAC-protected, and no free attempt is gained by killing the process.
- `Initializing` always resolves, never crashes the process, and destroys nothing on a transient error.
- First screens built to the engineering standards (UDF, stateless composables, accessibility, `FLAG_SECURE`, edge-to-edge).
- A smoke test on the minified app through the real UI.

**Non-Goals:**
- Biometrics: wrap key, offer, unlock, invalidation.
- `ReAuthenticator` and `AuthToken`.
- `SecuritySettings`, including the wipe toggle and its warning UI.
- The database schema and opening the database. This change creates no database file; the DB key is derived in change 4 when Room arrives.
- Backup import and full wipe actions.
- The Security screen.

## Decisions

### D1. Navigation: Navigation 3
The top-level screen is a pure function of `VaultState`. Inside `NotCreated` there is a short flow: enter, confirm, warning. Inside `Unrecoverable` there are two informational destinations.

**Chosen:** Navigation 3 (`navigation3-runtime` and `navigation3-ui` 1.2.2, plus `lifecycle-viewmodel-navigation3` 2.11.1).
- The back stack is a plain observable list owned by app code. A `RootViewModel` rebuilds it from `VaultState`, so "the vault locked" is a state change that replaces the stack, not a navigation call that could be forgotten.
- Keys are `@Serializable` data objects or classes, with no route strings.
- It is the library Google recommends for new Compose apps, and its stable line is already 1.2.
- The official `navigation-3` skill is installed by task 3.1.

**Alternatives:**
- *Navigation Compose 2.10 with type-safe routes.* Mature, but it owns the back stack. Forcing it to follow `VaultState` needs `popUpTo` and `launchSingleTop` choreography on every state change, which is exactly the error-prone part.
- *No library, a `when (state)` plus a local step enum.* The smallest option. But it gives no back-stack handling, no saveable state per destination and no `ViewModel` scoping per entry, and change 4 (list, detail, edit, generator) would need a library anyway.

`kotlinx-serialization` is needed for the `@Serializable` keys. The plugin and runtime are added to `:app` only; the SDK does not use them (D2).

### D2. `vault.keys` binary layout, no serialization library
`oss-local-database.md` allows Protobuf or CBOR. Neither is needed for one small, fixed record, and both would add a dependency to the security module.

**Decision:** a hand-written big-endian layout. The file is a header followed by a body:

- **Header:** magic `KYVK` (4 bytes), `format_version` (u8), and body length (u16).
- **Body:** a sequence of fields in a fixed order. Every variable-length field carries a u8 length checked against an exact or maximum value.
- **Maximum file size:** 512 bytes, far above the ~180 bytes of version 1. A larger file is rejected after reading at most that many bytes (`File.length()` checked first, then a bounded read), so a huge file is never loaded whole.

The fields are, in order:

| # | Field | Encoding |
|---|---|---|
| 1 | magic | 4 bytes `KYVK` |
| 2 | `format_version` | u8, `1` |
| 3 | `kdf_algorithm` | u8 code (`1` = Argon2id) |
| 4 | `kdf_salt` | u8 length (16) + bytes |
| 5 | `kdf_memory_kib`, `kdf_iterations`, `kdf_parallelism` | 3 × i32 |
| 6 | `vk_wrapped_by_pin` | u8 length (61) + bytes |
| 7 | `vk_wrapped_by_biometric` | u8 length, `0` = absent, + bytes |
| 8 | `failed_attempts` | i32 |
| 9 | `lockout_remaining_ms` | i64 |
| 10 | `lockout_step` | u8, index into the schedule of the active or next wait |
| 11 | `wipe_after_failures` | u8 0 or 1 |
| 12 | `auto_lock`, `clipboard_timeout` | u8 explicit codes, not ordinals |
| 13 | `created_at` | i64 epoch milliseconds, informational |
| 14 | `attempts_mac` | 32 bytes |

- **Aliases are not stored.** They are constants of `format_version` 1, which avoids a string field that a tampered file could point elsewhere.
- **Parsing is strict and total.** The parser is a pure function `ByteArray -> KeysFileRecord?` over a bounded cursor that checks every read against the remaining bytes. It never throws.
  - Any of these makes the file "unreadable":
    - wrong magic;
    - unknown version or code;
    - a body length that disagrees with the file;
    - a length prefix above its limit or beyond the end;
    - a negative counter or wait;
    - a counter above 10 000;
    - a wait above the policy maximum;
    - an out-of-range step;
    - trailing bytes.
  - On "unreadable" the caller tries `vault.keys.prev` (oss-local-database §2.1).
  - Tests feed it random byte arrays (fixed seeds, 0 to 1 024 bytes), every truncation of a valid file, every single-byte change of a valid file, and every length prefix set to 0, its limit + 1 and 255. They assert that no exception escapes and that each result is either a valid record or "unreadable" (spec "Robust key file parsing").
- **MAC input:** `"kyuri/attempts/v1" ‖ kdf_salt ‖ failed_attempts ‖ lockout_remaining_ms ‖ lockout_step ‖ wipe_after_failures ‖ auto_lock ‖ clipboard_timeout`, in the same fixed-width encoding.
  - The salt binds the MAC to this vault, so the attempts block of an older file of another vault cannot be replayed.
  - Fixed widths make the encoding injective.
- **Writes:** every write goes through `android.util.AtomicFile`. The committed file is first copied to `vault.keys.prev`, also atomically. Both files live in `noBackupFilesDir`.

**As built (task 2.2, reviewed).** The implementation tightens this layout. `oss-local-database.md` §2.1 documents it and is the reference:
- **Size.** The body length is a separate header field, so there are 15 elements. A version-1 file without biometrics is 156 bytes, not about 180.
- **Exact lengths and bounds.** `kdf_salt` is exactly 16 bytes and `vk_wrapped_by_pin` exactly 61. The biometric field, when present, is 1 to 128 bytes. `created_at` must be ≥ 0, and `wipe_after_failures` other than 0 or 1 is unreadable.
- **KDF sanity caps.** Memory 1 to 1,048,576 KiB, iterations 1 to 64, parallelism 1 to 16. The MAC does not cover the KDF parameters, so the caps keep a tampered file from requesting huge allocations. A KDF value changed within the caps derives a different KEK and behaves as a wrong PIN, with the attempt counted.
- **`.prev` handling.** The committed file is copied to `vault.keys.prev` only if it parses. If the committed file is unreadable, the write is refused. An I/O error never falls back to `.prev`. On API 30 the legacy `AtomicFile` `.bak` is handled.

**Alternatives:**
- *Protobuf-lite or CBOR.* Rejected: a new dependency and generated or reflective code in the security module, for 14 fields.
- *JSON.* Rejected: it is text, so a key could be parsed into a `String`, and its parsing is looser.

### D3. Attempts integrity key `kyuri_vault_attempts_v1`
- **Spec:** Keystore HMAC-SHA256, `PURPOSE_SIGN`, non-exportable, no user authentication, StrongBox first with a TEE fallback. It uses the same `DeviceSecretKey` pattern, generalized to a small internal `KeystoreHmacKey(alias, unlockedDeviceRequired)`.
- **No `setUnlockedDeviceRequired`**, unlike the PIN key (change 2, D12). The 30-second checkpoint of a running wait, and the `ON_STOP` checkpoint, happen while the screen may be off. A key that refuses use while the device is locked would make those writes fail, and a failed checkpoint must not shorten or lose a wait.
  - The MAC key protects integrity, not confidentiality, and using it reveals nothing about the PIN.
  - The risk of a hooked process using it while the device is locked is forging a counter reset. That gains nothing without also passing the PIN key, which does require an unlocked device.
- **Failure mapping:**
  - key missing at load → `Unrecoverable(ATTEMPTS_MAC_UNVERIFIABLE)`;
  - mismatch with a working key → maximum wait, which is step = last and remaining = last wait;
  - transient Keystore error → `Locked`, and the next operation returns `Storage`.

### D4. Creation sequence and rollback
`setup.create(pin, confirmation, acknowledged)` runs under the vault `Mutex` (D5) and does the following, in order:
1. **State check:** `Locked` or `Unlocked` → `AlreadyCreated`; `Initializing` or `Unrecoverable` → `InvalidState`.
2. **Argument checks:** the PIN is validated (`Trivial(reason)` → `Failure(WeakPin(reason))`, `Incomplete` → `Failure(WeakPin(null))`, see D10); mismatch → `PinMismatch`; not acknowledged → `UnrecoverableNotAcknowledged`. Nothing is created yet.
3. Leftover keys with the two aliases are deleted. The state is `NotCreated`, so they are stale.
4. Create `kyuri_vault_pin_v1` and `kyuri_vault_attempts_v1`.
5. Generate salt and VK, then `deriveKek` with the policy `kdf` (Keystore first, then Argon2id), then wrap the VK.
6. Build the record with counter 0 and default settings, MAC it, write `vault.keys` (no `.prev` yet).
7. Hand the VK to a session `VaultKeyHolder` and move to `Unlocked`.

Any failure or cancellation from step 3 to step 6 runs the rollback under `NonCancellable`: delete both keys and any partial `vault.keys`, zero the VK, KEK and salt buffers, state stays `NotCreated`. Cancellation is rethrown and typed failures are returned. The KEK and every intermediate array are zeroed in `finally`.

### D5. Unlock sequence (attempt counted first)
`session.unlockWithPin(pin)` holds one process-wide `Mutex` shared with creation, reset, wipe and settings writes:
1. **State check:** `Unlocked` → `Success`, with nothing touched; not `Locked` → `Failure(InvalidState)`.
2. If a wait is active → `LockedOut(remaining)`. Nothing is counted.
3. `failed_attempts + 1` is written with its MAC, durably, before any check.
4. `deriveKek` with the recorded parameters (D4). Its failures map as follows:
   - **Device-locked refusal only** → write the counter back to its previous value and return `Failure(Locked)`. The PIN key reports this as a dedicated internal outcome `DeviceLocked`, distinct from every other failure. It is set only for the Keystore's device-locked refusal: the `KeyStoreException` "Device locked" on API 30 to 35, and the public `KeyStoreException` error code on API 33+ where it exists. `UserNotAuthenticatedException` is not included: the PIN key needs no user authentication, so that exception means something else and is treated as any other error. Any other failure, including an unexpected exception, `InsufficientMemory` and cancellation, keeps the attempt counted. A test checks each case;
   - `KeyInvalidated` → `Unrecoverable(KEY_INVALIDATED)`;
   - `InsufficientMemory` or `Storage` → return the failure, and the attempt stays counted.
5. Unwrap the VK.
   - **`IntegrityFailure` is a wrong PIN.** Apply the policy (D6). Then:
     - if wipe is enabled and `failed_attempts ≥ wipeAtAttempt`, run the wipe (D9) and return `VaultWiped`;
     - otherwise, if a wait starts, persist it and return `WrongPin(attemptsBeforeLockout = 0, …)`, so the next attempt gets `LockedOut`, as in the scenario "Fifth failure";
     - otherwise return `WrongPin(remaining free attempts, attemptsBeforeWipe or null)`.
6. **Success:**
   - write counter 0 and step 0 with the MAC;
   - commit `Unlocked` only if the session epoch did not change (engineering-standards D7); otherwise zero the VK and return `Failure(Locked)`;
   - create the session scope.

`PinInput` is borrowed: the SDK reads its chars inside `useChars` and never keeps them, and the caller closes it. All work is on injected dispatchers; Argon2 runs on `default`, files and Keystore on `io`.

### D6. Lockout policy and timing
- **Pure policy.** `LockoutPolicy(policy)` is a pure function of `(failedAttempts, step)` that returns the next wait and step.
  - With `freeAttempts = 5`, failures 1 to 4 have no wait.
  - Failure 5 starts `schedule[0]` (30 s), failure 6 `schedule[1]`, and so on.
  - From the 9th failure the last entry (1 h) repeats.
  - It is tested exhaustively with unit tests.
- **Running wait.** It is anchored to `VaultClock.elapsedRealtime()` at start. `lockoutCountdown: StateFlow<Duration?>` is driven by a coroutine in `vaultScope` that ticks every second with `delay`, so tests use virtual time.
- **Checkpoints.** `lockout_remaining_ms` is written when the wait starts, every 30 s, and on process `ON_STOP`. A checkpoint is rounded **up** to the next whole second and never written below the true remaining time.
- **End of the wait.** The state emits `Locked(lockout.waiting = false)` and the countdown emits `null`.
- **On load.** The wait resumes from the checkpoint against the new process's monotonic anchor. A reboot can lengthen it by at most one checkpoint interval and never shortens it.
- **Wall-clock time is never read** for lockout. Tests move a fake wall clock by ±1 day and assert no effect.

### D7. Session, lock and auto-lock
- **Session.** Per engineering-standards D7: a session epoch (`AtomicLong`), a session `Job` child of `vaultScope`, and `VaultKeyHolder` for the VK. This change has no database to close.
- **`lock(reason)`.** Synchronous and a no-op unless `Unlocked`. It increments the epoch, releases the holder (zeroing it), cancels the session job and moves to `Locked`.
- **Idle timer.**
  - `onUserInteraction()` stores `elapsedRealtime` in an `AtomicLong` (cheap).
  - A session coroutine sleeps until `lastInteraction + autoLock` and re-checks, locking with `IDLE_TIMEOUT` if no interaction happened.
  - It is tested with virtual time.
- **Background.** The SDK registers a `DefaultLifecycleObserver` on `ProcessLifecycleOwner` (new `lifecycle-process` dependency in `:vault-sdk`). Registration happens on the main thread from `initialize()` through a new `VaultDispatchers.main`.
  - On `ON_STOP` it records `elapsedRealtime` and writes the lockout checkpoint if a wait is active.
  - On `ON_START` it compares the background time with `autoLock`, **before** the app composes vault content. `ON_START` of the process owner is dispatched before the activity's first frame, so it works for a process that was frozen (no timer ran).
  - If the time is exceeded, it locks with `BACKGROUND_TIMEOUT`.
- **Lifecycle seam.** The lifecycle source is an internal interface, so unit tests drive `ON_STOP` and `ON_START` without Android.
- **`autoLock`** comes from `vault.keys`. If the MAC fails it is the policy default; until settings exist it is always the default.

### D8. Initialization and error handling
`initialize()` runs on `io` under the `Mutex` and resolves `Initializing` with the table of oss-local-database §2.1:
1. **No `vault.keys` and no `.prev`.** If a database file or either Keystore alias exists, those are leftovers of an interrupted wipe: delete them. Then `NotCreated`.
2. **Read the record.** Read `vault.keys`; if it is unreadable, read `.prev`; if both are unreadable → `Unrecoverable(KEYS_FILE_CORRUPTED)`.
3. **Check the keys.** PIN key missing → `Unrecoverable(KEY_INVALIDATED)`. Attempts key missing → `Unrecoverable(ATTEMPTS_MAC_UNVERIFIABLE)`.
4. **Verify the MAC.** Mismatch → maximum wait (D3). Match → resume any wait (D6). Either way → `Locked`.

A **transient** Keystore or I/O error leaves `Locked` with a "needs reload" flag, so the next operation retries the load and returns `Storage` if it fails again; nothing is destroyed.

`initialize()` catches `Exception`, never `CancellationException`, at its top, and treats an unexpected one like a transient error. This is the follow-up from change 2: an exception can no longer escape `vaultScope` and crash the process. `Error`s still propagate.

### D9. Wipe and reset
One internal `VaultEraser` serves the wipe at the 10th failure and `setup.resetUnrecoverable("BORRAR")`, and later `wiper.wipe` in change 5. It runs in this order under `NonCancellable`:
1. `vault.keys` and `.prev`;
2. the database file and its `-wal`/`-shm` siblings, if any;
3. both Keystore aliases.

It then zeroes the in-memory keys and moves to `NotCreated`. If the process dies in between, D8 step 1 cleans up.

`wipe_after_failures` can only be set through an internal function in this change, used by tests. The public toggle with re-authentication arrives with `SecuritySettings`.

### D10. Public API added
Every addition is reflected in `oss-sdk-api.md`, `vault-sdk.api` and the contract tests (skill `sdk-api-change`).
- **`KyuriVault`:** `setup`, `keypad`, `session`.
- **`VaultState`:** `Locked(biometricEnabled, biometricInvalidated, lockout)`, `Unlocked`, `Unrecoverable(reason)`; also `Lockout` and `UnrecoverableReason`. The biometric fields stay in `Locked` and are always `false` for now, so biometrics later does not break the type.
- **`com.kyuri.vault.setup`:** `VaultSetup` (`validatePin`, `create`, `resetUnrecoverable`), `PinValidation`, `TrivialPinReason`. `biometricAvailability` is deferred.
- **`com.kyuri.vault.keypad`:** `PinKeypad`, `KeypadMode`, `KeypadLayout`, `PinInput`.
- **`com.kyuri.vault.session`:** `VaultSession` (`unlockWithPin`, `lock`, `onUserInteraction`, `lockoutCountdown`), `UnlockResult` (without `BiometricInvalidated`), `LockReason`.
- **`VaultError.WeakPin(reason: TrivialPinReason?)`,** used by `create` when the PIN is trivial (`reason` set) or incomplete (`reason = null`). The catalog lists `WeakPin` as planned until its payload existed; its payload type now exists.

Members are added to interfaces only the SDK implements; the app does not implement them.

### D11. Keypad and `PinInput`
- **Shuffled layout:** `SecureRandom` plus Fisher–Yates over `0..9`. A `java.util.Random` seam is used only by the 100 000-layout uniformity test, which has a fixed seed and a chi-square bound.
- **`FIXED`** returns `1 2 3 4 5 6 7 8 9 0`.
- **`PinInput`** has a fixed `CharArray(pinLength)` and accepts digits `0..9` only (anything else is a programming error). `clear` and `close` zero the array, and `toString()` is `PinInput(***)`.
  - It is used from the main thread by the app and borrowed by the SDK inside the `Mutex`.
  - A single-thread contract is documented, and `close()` during an SDK read is prevented by the same read-write lock pattern as `SecretValue`.

### D12. Trivial PIN rules and common list
- **Rules:**
  - `ALL_SAME`: one distinct digit.
  - `SEQUENCE`: each digit is the previous one ±1, with no wrap-around; this covers 123456, 654321, 234567 and so on.
  - `REPETITION`: a period of 2 or 3, such as 121212 or 123123.
  - `COMMON`: membership in a vendored list.
- **The list must come from a published, citable source with a license that allows redistribution**, for example a 6-digit PIN blocklist from published research. The implementer reports the candidate source, license and size to the orchestrator before vendoring it.
- The file goes to `vault-sdk/src/main/resources` or a generated Kotlin array, with a `SOURCES.md` entry and a checksum test, like the change 2 vectors.
- **Fallback, approved by the user:** if no source has a usable license, `COMMON` is generated by rules, with no vendored list:
  - dates `DDMMYY`, `MMDDYY` and `YYMMDD` (valid days and months);
  - years `19xx` and `20xx` combined with any two digits, to cover year-based PINs;
  - columns and diagonals of the phone keypad, as sequences and concatenations of 3-digit runs (`147258`, `258369`, `369258`, `2580…`, `159357`, `753951`, …).

  These are added to the `ALL_SAME`, `SEQUENCE` and `REPETITION` rules. The exact rule set is listed in the KDoc and tested case by case.

### D13. App architecture
- **Activity.** A single `MainActivity`:
  - `FLAG_SECURE` set before content, as today;
  - `enableEdgeToEdge()`, with insets per the `edge-to-edge` skill;
  - `onUserInteraction()` forwards to `vault.session.onUserInteraction()`;
  - text input forwards too, through the keypad's own key handler.
- **`RootViewModel`** (Hilt) maps `vault.state` to a back stack (D1).
- **One ViewModel per flow:**
  - `CreatePinViewModel`, for steps enter, confirm and warning, holding two `PinInput`s that it closes on every exit path;
  - `UnlockViewModel`, for the layout, dots, the wrong-PIN message, `lockoutCountdown` and the lockout-disabled state;
  - `UnrecoverableViewModel`.
- **Screens** are stateless composables that take an immutable UI state and lambdas (skill `compose-screen`). Strings are resolved in the UI from resource IDs.
- **TalkBack.** `AccessibilityManager.isTouchExplorationEnabled` is read in the UI layer and passed to the ViewModel as an event that selects `KeypadMode`. ViewModels hold no `Context`.
- **Keypad** composable:
  - 10 digit keys in `KeypadLayout.digits` order, plus delete and ✓;
  - 48 dp minimum targets and no persistent pressed highlight;
  - keys are 80 dp with 24 dp gaps (Figma) when the pad is 288 dp wide or more; on narrower windows keys and gaps scale down together and a key never goes below 48 dp (found in CI on a 320 dp emulator, task 8.1);
  - ✓ disabled until the input is complete;
  - 6 dots with a content description that announces the count, never the digits.
- **Visual reference.** The Figma pages PIN and "PIN - Estados" ("PIN - States"), read through the Figma MCP. If it is not authenticated, the implementer stops and asks the orchestrator, who asks the user.
- **Vault placeholder.** An empty state plus a lock button at the bottom (`session.lock()`), replaced in change 4.
- **Unrecoverable erase works now.**
  - The erase destination shows the destruction warning and a text field where the user types `BORRAR`. The phrase is not a secret, so a `String` is fine, and the comparison is exact (no trimming or case folding, as in the SDK).
  - The button stays disabled until the text matches. It then calls `setup.resetUnrecoverable`, and the state change (`NotCreated`) moves the app to creation.
  - Only "Restaurar copia de seguridad" ("Restore backup") is a pending destination.

### D14. Minified smoke test mechanism (gated by spike task 4.1)
The app has no library-consumer problem: R8 runs on the app with its own rules plus the AARs' consumer rules, which is the production situation.

**Candidate:**
- A `qa` build type in `:app`: `initWith(release)`, `isDebuggable = false` so R8 obfuscates, `matchingFallbacks += "release"`.
  - It is signed with the **debug key** and uses `applicationIdSuffix = ".qa"` and `versionNameSuffix = "-qa"`, so it can never be mistaken for, or installed over, a release.
  - It is excluded from any publication: no release, upload or artifact step builds or ships it. A Gradle check fails if any task named like `publish*`, `bundle*` or `upload*` for the `qa` variant is wired into CI. The README states it is for tests only.
- `testBuildType` is selected by a Gradle property (`-Pkyuri.minifiedTests`). The default stays `debug`, so the Compose UI tests run fast and unminified.
- AGP minifies the test APK against the app's mapping. `testProguardFiles` keeps only test classes and test frameworks, and an extended `checkR8TestRules` covers the app's test rules.
- CI runs the smoke test class in the `instrumented` job on both API levels, as a second Gradle invocation with the property. With the property set, the instrumentation runner argument `class` selects `MinifiedSmokeTest` only, locally and in CI. The test rules keep only the smoke package, so the other instrumented tests would fail there; they run on `debug`.

The spike (task 4.1) proves all of the following:
- it compiles;
- R8 runs on both APKs;
- the test drives the real UI of the minified app with UiAutomator;
- `Class.forName` of an SDK internal fails in the app process.

If it fails, the implementer stops and reports alternatives, without changing the public API or adding keep rules for app or SDK code.

**Spike outcome (task 4.1).** The spike found one gap. `androidx.test.runner` loads `androidx.tracing.Trace` at startup. The app does not use `androidx.tracing`, so R8 removes it from the app. AGP does not package it in the test APK, because the app already depends on it. The instrumentation process then crashes. A `testProguardFiles` rule cannot fix this, because it only reaches the test APK's R8 run. The user chose this resolution:
- The keep-rule ban covers the code under test: app, SDK, argon2kt and SQLCipher.
- Runtime libraries shared with the test framework are allowed only when listed here with their reason. The list has two entries:
  - `androidx.tracing`, loaded by `androidx.test.runner` at startup;
  - the Kotlin standard library (`kotlin.**`). Once the `androidx.tracing` rule was in place, the run crashed at startup again with `NoClassDefFoundError: kotlin.LazyKt`, needed by `androidx.test` and removed from the app by R8. The user chose to keep the whole standard library for `qa` instead of chasing single classes. It is runtime the app shares with the test runner, not code under test.
- Each listed package gets one rule, `-keep class <package>.** { *; }`, in `app/proguard-qa-rules.pro`. Only the `qa` build type uses that file, and release does not change.
- `checkR8TestRules` covers that file through `checkR8QaRules`. It accepts exactly the two listed rules, each once, and fails on any other rule, a missing or repeated one, or any broader wildcard.
- The app, the SDK, argon2kt and SQLCipher stay minified with only their own consumer rules. The smoke test still asserts that an SDK internal class is not found by its source name, so minification of the code under test stays proven. The cost of the decision: the smoke test no longer checks how R8 shrinks the Kotlin standard library itself.

**Crashed runs (found during the spike).** When the instrumentation process crashes before the first test, AGP writes one synthetic `android-test` / `testRunFailed` failure to the JUnit XML, but `connected<Variant>AndroidTest` still exits with code 0. This was reproduced on the normal `debug` run as well, with a runner that crashes on purpose. A crash after some tests have run already fails the task. The fix covers every instrumented run, normal and smoke, in both modules:
- `CheckConnectedTestResultsTask` finalizes every `connected<Variant>AndroidTest` task;
- it fails unless the XML shows at least one executed test (skipped tests and the synthetic suite do not count) and zero failures or errors;
- the results folder is emptied before each run, so stale results can never pass.
- the rule holds per device: AGP writes one results file per device. The final integration (8.1) found that an emulator that dropped offline left an empty file while the totals of the other device passed. Each file must now show at least one executed test.

It was verified to fail on the provoked `debug` crash and on the `qa` crash, and to pass on healthy runs.

**UI driver: UiAutomator, not compose-ui-test.** With the two rules above the runner started, but the first smoke test based on `createAndroidComposeRule` failed with `NoClassDefFoundError: kotlinx.coroutines.JobKt`.
- **Why compose-ui-test was discarded.** It shares `kotlinx.coroutines` and the Compose runtime with the app. R8 removes from the app whatever the app does not use, and the test APK relies on the app's copy. Keeping those libraries for `qa` would widen the exception list to libraries that the SDK itself uses, and probably keep growing.
- **The decision.** The user chose to drive the real UI of the minified app with UiAutomator.
  - **Version.** `androidx.test.uiautomator:uiautomator` 2.3.0, checked on Google Maven on 2026-12-10. Its POM depends only on `androidx.annotation`, `androidx.tracing` and `junit`. Version 2.4.x was rejected: it depends on `androidx.test:core` 1.7.0, which pulls `kotlinx-coroutines-core-jvm`.
  - **No shared runtime.** The app does not depend on UiAutomator, so the test APK packages it whole and shares no runtime with the app beyond the two listed entries.
  - **Shape of the test.** The smoke test uses no compose-ui-test, no `ActivityScenario` and no `androidx.test:core` API that could need coroutines. It starts the app through its launcher intent.
- **Stable locators.** Elements are found by `testTag` exposed as resource id (`testTagsAsResourceId`), never by text, so nothing depends on the device language.
  - The flag is a resource value: `true` only in the `qa` build type, `false` in debug and release.
  - The tag names live in one internal object of `:app`.
- **Unchanged.** The `qa` exceptions stay `androidx.tracing` and `kotlin`, and `checkR8QaRules` does not change.
- **`Class.forName` with a runtime-built name.** R8 rewrites a constant `Class.forName("…")` argument to the obfuscated name. With a constant, the lookup of `DefaultKyuriVault` succeeded as `xm` and the check proved nothing. The smoke test builds the source name at runtime, so R8 cannot rewrite it.

### D15. Documentation fixes for "calibration"
These four places drop "calibrates Argon2id" in favor of "records the policy KDF parameters":
- `oss-requirements.md` (risk row);
- `oss-user-stories.md` (HU-01);
- `oss-sdk-api.md` (the `create` KDoc);
- `oss-local-database.md` (the `kdf_memory_kib` row).

## Risks / Trade-offs

- **[Unlock exceeds 1.5 s (RNF-18) on slow devices or emulators]** → An instrumented test measures the whole unlock: counter write, Keystore, Argon2id at 64 MiB and unwrap. It logs the median and asserts a loose bound, as change 2 did for the database open. The parameters are never lowered.
- **[`ProcessLifecycleOwner` `ON_START` ordering relative to the first frame]** → The test returns from background past `autoLock` with a frozen-process simulation (fake clock) and asserts `Locked` before the vault screen is composed. If ordering is not guaranteed on some level, `MainActivity.onStart` also asks the SDK to check before `setContent` reacts. The SDK owns the rule; the app only triggers it.
- **[Wiping on a counted attempt that was really a transient error]** → Only a GCM `IntegrityFailure` on unwrap counts as a wrong PIN toward the wipe. Transient errors keep the attempt counted, per the spec, but never trigger the wipe by themselves: the wipe check runs only after a wrong-PIN result.
- **[Navigation 3 + Hilt ViewModel scoping]** → `hilt-lifecycle-viewmodel-compose` plus the `ViewModelStore` entry decorator. Verified in task 3.2 with a test that two entries get distinct ViewModels and that a popped entry's ViewModel is cleared, which closes its `PinInput`s.
- **[The common-PIN list license]** → D12 fallback, which needs the orchestrator's approval.
- **[Minified UI test mechanism]** → Spike 4.1 gates it, as in change 2.
- **[Figma access]** → If MCP access is not available, screens follow the existing Material theme and the spec texts. The visual pass is recorded as pending; behavior is not blocked.

## Migration Plan

- There is no persisted data yet: change 2 wrote no `vault.keys`. `format_version` 1 is the first format.
- Adding `VaultState` subtypes breaks exhaustive `when` in `:app`, which is updated in the same change.

## Open Questions

- The common-PIN source (D12): resolved in task 2.3 with the orchestrator's approval.
- Whether `ProcessLifecycleOwner` alone is enough for the background check on API 30 and 36 is confirmed by the instrumented test (Risks). The fallback is already defined.
