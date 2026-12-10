## 1. Public API and dependencies

- [x] 1.1 (implementer) Verify versions on Google Maven and add them to the catalog:
  - `androidx.lifecycle:lifecycle-process` for `:vault-sdk`;
  - for `:app`: `androidx.navigation3` runtime and UI, `lifecycle-viewmodel-navigation3`, `androidx.hilt:hilt-lifecycle-viewmodel-compose`, the kotlinx-serialization plugin and core, and the Compose UI test artifacts (`ui-test-junit4`, `ui-test-manifest`).

  `checkForbiddenDependencies` must still pass: the app gains no encryption, database or network dependency. Record the versions and the date in `oss-tech-stack.md` §3.
- [x] 1.2 (implementer) [`sdk-api-change`] Add the public types of design D10:
  - `KyuriVault.setup`, `keypad`, `session`;
  - the `VaultState` subtypes;
  - `Lockout` and `UnrecoverableReason`;
  - the `setup`, `keypad` and `session` packages;
  - `VaultError.WeakPin`.

  Back them with implementations that return `Failure(InvalidState)` until group 2. Then:
  - update `vault-sdk.api`;
  - add contract tests for exhaustive `when`, `toString` without secrets and no `[B` in signatures;
  - update the `oss-sdk-api.md` status rows;
  - update `:app` so it compiles with the new states, mapping them to the placeholder for now.

## 2. SDK

- [x] 2.1 (implementer) [crypto review] `KeystoreHmacKey(alias, unlockedDeviceRequired)`, generalized from `DeviceSecretKey` with no behavior change for the PIN key, and the attempts key `kyuri_vault_attempts_v1` (design D3).
  - The PIN key reports the Keystore's device-locked refusal as a dedicated internal outcome `DeviceLocked`, distinct from every other failure; `UserNotAuthenticatedException` is no longer mapped to it (design D5). Unit tests of the classification cover each exception type.
  - **Instrumented tests:**
    - the key is non-exportable;
    - the two keys are distinct;
    - the attempts key works while the device is locked, with the same lock procedure as change 2, D12;
    - the PIN key still refuses use while the device is locked.
- [x] 2.2 (implementer) [crypto review] `vault.keys` record, codec and store (design D2): header with magic, version and body length; length-prefixed fields with limits; 512-byte maximum with a bounded read; a total parser that never throws; MAC input encoding; `AtomicFile` plus `vault.keys.prev`.
  - **Unit tests:**
    - round-trip;
    - each malformed case (magic, version, codes, lengths, negatives, trailing bytes) is unreadable;
    - the MAC input is injective across fields;
    - each MAC-covered field edited fails verification;
    - salt binding;
    - fuzzing for spec "Robust key file parsing": random arrays (fixed seeds, 0 to 1 024 bytes), every truncation, every single-byte change and every length prefix at 0, limit + 1 and 255. No exception escapes, and each result is a valid record or "unreadable";
    - a file above 512 bytes is rejected without reading it whole.
  - **Instrumented tests:**
    - an interrupted write leaves the old or new content, simulated by failing after `startWrite`;
    - the recovery copy is used when the current file is corrupted.
- [x] 2.3 (implementer) [crypto review] Keypad and PIN validation (design D11, D12):
  - `PinKeypad` (`SecureRandom` Fisher–Yates; `FIXED`);
  - `PinInput` (zeroing, safe `toString`, digits only, close during an SDK read);
  - `validatePin` with the four rules.

  Tests cover:
  - the layout permutation;
  - a 100 000-layout chi-square uniformity check with a fixed seed;
  - every trivial-rule scenario and the valid near-misses (for example 123457, 121213);
  - `Incomplete`.

  **Before vendoring a common-PIN list, report the source, license and size to the orchestrator and wait for approval.** If none has a usable license, implement the fallback approved by the user (design D12): dates `DDMMYY`/`MMDDYY`/`YYMMDD`, years `19xx`/`20xx`, and keypad columns and diagonals. Test each pattern case by case, plus valid near-misses.
- [x] 2.4 (implementer) [crypto review] Lockout policy and timing (design D6):
  - pure `LockoutPolicy`;
  - countdown flow;
  - checkpoints (start, every 30 s, `ON_STOP`), rounded up.

  Tests with `runTest` and virtual time cover:
  - every step of the schedule;
  - the 9th failure onward repeating 1 h;
  - restart during a wait never shorter;
  - reboot simulated (new monotonic anchor) never shorter than remaining minus 0;
  - the wall clock moved ±1 day has no effect;
  - the wait ends with `Locked(waiting = false)` and the countdown at `null`.
- [x] 2.5 (implementer) [crypto review] [`kotlin-coroutines`] State machine and initialization (design D8):
  - `VaultStateMachine` transitions for `Locked`, `Unlocked`, `Unrecoverable` and `NotCreated` after a wipe;
  - `initialize()` resolution table, leftover cleanup and the "needs reload" transient path;
  - a top-level `catch (e: Exception)` that never catches `CancellationException`;
  - remove the `@Suppress("unused")` on the clock and config.

  Tests cover every row of the oss-local-database §2.1 state table, "invalid from `Initializing`" for every operation, and an unexpected exception in `initialize()` not crashing (it reaches `Locked` and the next operation returns `Storage`).
- [x] 2.6 (implementer) [crypto review] [`kotlin-coroutines`] `setup.create` (design D4). Tests:
  - every spec scenario of "Vault creation with a PIN", including policy parameters recorded and creation failing for lack of memory;
  - cancellation at each step (after key creation, after derivation, before the write) leaves no key, no file and `NotCreated`;
  - stale aliases are deleted;
  - the KEK, VK and salt buffers are zeroed.
- [x] 2.7 (implementer) [crypto review] [`kotlin-coroutines`] `session.unlockWithPin` (design D5).
  - **Tests**, every scenario of:
    - "Unlock with PIN";
    - "Attempt counted before verification", where process death is simulated by failing after the counter write and reloading;
    - "Staggered lockout after failed attempts";
    - "Optional wipe after 10 failures";
    - "Operations in the wrong state";
    - "Unrecoverable vault" (unlock path).
  - **Also tested:**
    - only the device-locked refusal restores the counter. Each other failure keeps the attempt counted, with one test per case: a transient Keystore error, an I/O error, `InsufficientMemory`, an unexpected exception, cancellation during Argon2id and `UserNotAuthenticatedException`;
    - `KeyInvalidated` during an unlock leads to `Unrecoverable`;
    - a lock during an unlock gives `Failure(Locked)` and the VK is zeroed (epoch).
  - **Instrumented:** a full create, then a wrong PIN, then unlock on API 30. Measure the unlock time (RNF-18): log the median and assert a loose bound.
- [x] 2.8 (implementer) [crypto review] [`kotlin-coroutines`] Lock and auto-lock (design D7):
  - `lock(reason)`, `onUserInteraction`, the idle timer;
  - the background check through `ProcessLifecycleOwner` behind an internal lifecycle seam;
  - `VaultDispatchers.main`.

  Tests with virtual time cover:
  - every scenario of "Automatic and manual lock" (including "Default idle time" at exactly 1 min and "Short background stay"), "Interaction tracking" and "Lock check on return from background", including a frozen process (no timer ran, fake clock jumped). The `RevealedSecret` and database-key parts of "Memory cleared" are tested in change 4, when those exist; here the Vault Key and `PinInput` parts are tested;
  - lock no-op outside `Unlocked`;
  - session work cancelled on lock.
- [x] 2.9 (implementer) [crypto review] Wipe and reset (design D9):
  - `VaultEraser` (order, `NonCancellable`);
  - the wipe at the 10th failure, and "Off by default" (a new vault records it off; 10 failures never wipe);
  - `setup.resetUnrecoverable` with every scenario of "Reset of an unrecoverable vault" except "Restore after reset" (change 5);
  - an interrupted wipe cleaned up at the next start.
- [x] 2.10 (orchestrator) [`android-security-review`, `kotlin-coroutines`, `design-patterns`] Line-by-line review of group 2 against the specs and design.
- [x] 2.11 Verification:
  - `./gradlew verifyLocal`;
  - `:vault-sdk:connectedDebugAndroidTest` on API 30 and API 36 emulators;
  - `vaultSdkCoverageVerification` (≥ 80 %).

## 3. App foundation

- [x] 3.1 (orchestrator) Install the official `navigation-3` skill from `android/skills` (same procedure as `edge-to-edge`) and update `multi-agent-workflow.md` §6.
- [x] 3.2 (implementer) [`compose-screen`, `navigation-3`, `edge-to-edge`] Navigation and root (design D1, D13):
  - `@Serializable` keys;
  - `RootViewModel` building the back stack from `VaultState`;
  - `NavDisplay` with the `ViewModelStore` entry decorator and Hilt ViewModels;
  - `enableEdgeToEdge()` with `FLAG_SECURE` kept;
  - `onUserInteraction` forwarding;
  - a splash for `Initializing`.

  Tests (JVM, fake state) cover:
  - every `VaultState` maps to the right stack;
  - a lock while unlocked replaces the stack;
  - a popped entry's ViewModel is cleared.
- [x] 3.3 (implementer) Shared keypad composable (design D13):
  - keys in `KeypadLayout.digits` order, delete, ✓ disabled until complete;
  - 6 dots announcing the count only;
  - 48 dp targets;
  - no persistent pressed state.

  Compose UI tests cover the layout order, ✓ enabling and TalkBack descriptions.

## 4. Minified smoke test spike

- [x] 4.1 (implementer) [crypto review] Spike (design D14): add the `qa` build type with the debug signing key, `applicationIdSuffix = ".qa"` and `versionNameSuffix = "-qa"`, plus the property-selected `testBuildType`. Add a check that fails if a publish, bundle or upload task of the `qa` variant is wired into CI. then write a trivial smoke test that launches the minified app and asserts the splash or creation screen, plus `Class.forName` of an SDK internal failing in the app process. Verify on an API 30 emulator that:
  - it compiles;
  - R8 runs on the app and test APKs;
  - the test passes.

  Report the exact configuration and the mapping paths. **If any step fails, stop and report to the orchestrator with the failure and alternatives; do not add keep rules for app, SDK or library code and do not change the public API.**

## 5. Screens

- [x] 5.1 (implementer) [`compose-screen`, `edge-to-edge`] Creation flow: "Ingresa PIN" ("Enter PIN"), "Confirma PIN" ("Confirm PIN"), the non-recovery warning with its checkbox (`CreatePinViewModel`). It covers:
  - the trivial message "PIN muy fácil de adivinar" ("PIN too easy to guess");
  - the mismatch message "El pin no coincide" ("PIN doesn't match");
  - back behavior;
  - a new layout on every appearance;
  - `PinInput`s closed on every exit path.

  Use the Figma pages PIN and "PIN - Estados" ("PIN - States"); if the Figma MCP is not authenticated, stop and ask the orchestrator. Strings in `values/` (Spanish) and `values-en/`. Compose UI tests cover every scenario of "PIN screen flow" for creation.
- [x] 5.2 (implementer) [`compose-screen`, `edge-to-edge`] Unlock screen (`UnlockViewModel`):
  - shuffled or fixed keypad according to TalkBack;
  - "PIN incorrecto" ("Wrong PIN") with the attempts left;
  - the lockout countdown with the keypad disabled and a polite live region (no per-second announcements);
  - a new layout after an error and after the wait.

  Compose UI tests cover every scenario of "Lockout countdown screen" and the wrong-PIN feedback.
- [x] 5.3 (implementer) [`compose-screen`] The unrecoverable screen (design D13):
  - "Borrar y empezar de nuevo" ("Erase and start over") works now: the destruction warning, a field where `BORRAR` must be typed exactly, a button enabled only then, and `setup.resetUnrecoverable`, after which the state moves the app to creation;
  - "Restaurar copia de seguridad" ("Restore backup") opens a "not available yet" destination that deletes nothing;
  - the vault placeholder with the lock button at the bottom.

  Compose UI tests cover every scenario of "Unrecoverable screen" and "Manual lock". An instrumented test with a real vault forced to `Unrecoverable` checks that erase deletes the files and keys and shows "Ingresa PIN" ("Enter PIN").
- [x] 5.4 (implementer) Accessibility test helper used by all screen tests: it fails on a clickable node without a content description or text, and on a touch target smaller than 48 dp (quality-gates "UI tests of the screens").
- [x] 5.5 (orchestrator) [`compose-screen`, `android-security-review`] Review of the app diff: UDF, no `Context` in ViewModels, no secrets in `String`, `PinInput` lifecycle, `FLAG_SECURE`, accessibility.

## 6. Release smoke test

- [x] 6.1 (implementer) [crypto review] The full smoke test on the minified app (quality-gates "Release smoke test on the minified app"): create, lock with the button, a wrong PIN showing the attempts left, then unlock. Extend `checkR8TestRules` to the app's test rules file.
- [x] 6.2 (implementer) CI: run the smoke test in the `instrumented` job on both API levels, as a second Gradle invocation with the minified-tests property, keeping the retry logic and the failure-report upload. Verify that the YAML parses.
- [x] 6.3 (orchestrator) [`r8-analyzer`] Review the app and test keep rules; confirm that no rule exists only to make the test pass.

## 7. Documentation

- [x] 7.1 (implementer) [crypto review] `oss-local-database.md` §2.1: the binary layout of design D2, the MAC input, `kyuri_vault_attempts_v1` and why it does not require an unlocked device (D3). Also the calibration wording (D15).
- [x] 7.2 (implementer) `oss-sdk-api.md`: status rows for every type added, the `create` KDoc wording (D15), `VaultError.WeakPin`. `oss-requirements.md` and `oss-user-stories.md`: the calibration wording (D15). `oss-tech-stack.md`: navigation and serialization in §3, the `qa` build type and the smoke test in §5 and §10 (change 3 part done; change 4 still extends it).
- [x] 7.3 (implementer) `traceability.md`: the requirements added or modified by this change. Verify that every requirement header of the deltas appears.
- [x] 7.4 (orchestrator) Review the documentation diff against the specs.

## 8. Integration

- [x] 8.1 (orchestrator) Run:
  - `openspec validate create-and-unlock --strict`;
  - `./gradlew verifyLocal`;
  - the instrumented tests of all modules on API 30 and 36;
  - the smoke test on minified code;
  - the coverage gate.

  Done when all pass.

## Workflow follow-up

- The user reviews the diff; no commit is made without explicit approval.
- After the pull request has every CI job green, run `openspec verify` and archive the change.
