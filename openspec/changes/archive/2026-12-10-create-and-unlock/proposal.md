## Why

Change `encryption-and-keys` built the cryptographic base as internal components, but nothing calls them yet: the vault cannot be created, opened or locked, and `VaultState` never leaves `Initializing` when files exist. This change delivers the first end-to-end user value (HU-01 create, HU-04 unlock, HU-05 lockout) and the first screens, and with them the release smoke test that was deferred from change 2.

## What Changes

**SDK (`:vault-sdk`), all security tasks tagged `[crypto review]`, implemented before the app:**
- `vault.keys`:
  - versioned binary format written by the SDK (no new serialization dependency);
  - atomic replacement through `AtomicFile`, with a `vault.keys.prev` recovery copy;
  - an attempts MAC computed with a new Keystore HMAC key `kyuri_vault_attempts_v1`.
- `setup.create`:
  - requires a valid PIN, an identical confirmation and the acknowledged non-recovery warning;
  - generates salt and Vault Key, creates both Keystore keys, derives the KEK, wraps the VK and writes `vault.keys` last;
  - rolls back fully on cancellation or failure;
  - leaves the vault `Unlocked`.
- **Argon2id parameters on creation:** "calibrate Argon2id" is replaced by "record the KDF parameters of the active policy". The policy forbids lowering them, so calibration could only measure, never change.
- `setup.validatePin`: rules for all-same, sequence, repetition and most-common PINs. The common-PIN list comes from a cited public source.
- **Keypad:**
  - `keypad.newLayout(SHUFFLED | FIXED)`: `SecureRandom` plus Fisher–Yates;
  - `keypad.newInput()`: a `PinInput` over a zeroed `CharArray`, never a `String`.
- `session.unlockWithPin`:
  - serialized with a `Mutex`;
  - the attempt is counted and persisted with its MAC **before** the PIN is checked;
  - KEK derivation, VK unwrap and a session-scoped `VaultKeyHolder`;
  - the counter resets on success;
  - results: `WrongPin(attemptsBeforeLockout, attemptsBeforeWipe)` or `LockedOut(remaining)`.
- **Staggered lockout** (30 s, 1 min, 5 min, 15 min, then 1 h):
  - measured with the monotonic `VaultClock`;
  - checkpointed as a remaining duration;
  - `session.lockoutCountdown` reports the remaining wait;
  - a MAC mismatch applies the maximum wait.
- **Optional wipe at the 10th failure** (RF-28): SDK mechanism only, off by default. `UnlockResult.VaultWiped` moves the state to `NotCreated`. The settings toggle and its re-authentication arrive with the Security screen in a later change.
- **Lock:**
  - manual `session.lock()`, idle timeout and background timeout;
  - `session.onUserInteraction()`;
  - a background check driven by the process lifecycle that works for a frozen process;
  - locking zeroes the keys and cancels key-using work.
- **States:**
  - `Initializing` resolves to `NotCreated`, `Locked` or `Unrecoverable(reason)`;
  - leftovers of an interrupted wipe are cleaned up;
  - `setup.resetUnrecoverable("BORRAR")`.
- **Follow-ups from change 2:**
  - error handling in `initialize()`, so an exception can no longer crash the process;
  - `Locked` and `Unrecoverable` transitions in `VaultStateMachine`;
  - "invalid from `Initializing`" tests;
  - remove the `@Suppress("unused")` on the clock.
- **Public API**, all additive:
  - `KyuriVault.setup`, `keypad`, `session`;
  - `VaultState.Locked`, `Unlocked`, `Unrecoverable`, `Lockout`, `UnrecoverableReason`;
  - `VaultSetup`, `PinValidation`, `TrivialPinReason`, `PinKeypad`, `KeypadMode`, `KeypadLayout`, `PinInput`;
  - `VaultSession` (without biometric members), `UnlockResult` (without `BiometricInvalidated`), `LockReason`.

  Adding states to the sealed `VaultState` makes existing exhaustive `when` expressions incomplete. The only consumer is `:app`, updated in the same change. Biometric members are added in the change that brings biometrics.

**App (`:app`), after the SDK:**
- Navigation with **Navigation 3**; design D1 compares it with Navigation Compose. The `navigation-3` skill is installed.
- **Screens:**
  - "Ingresa PIN" ("Enter PIN"), "Confirma PIN" ("Confirm PIN"), the non-recovery warning with confirmation;
  - unlock with the shuffled keypad and ✓, wrong-PIN feedback with attempts left;
  - lockout countdown with the keypad disabled;
  - fixed keypad when TalkBack is active (RNF-23);
  - a minimal `Unrecoverable` screen with clearly labelled "restore backup" and "erase" destinations (their actions arrive with backup and wipe);
  - an empty vault placeholder with a lock button.
- **Quality and interaction:**
  - `FLAG_SECURE` stays on every window and the app is edge-to-edge;
  - the app reports touches to `onUserInteraction`;
  - Spanish and English strings.
- **References:** the Figma pages PIN and "PIN - Estados" ("PIN - States") are the visual reference, and the `compose-screen` and `edge-to-edge` skills apply.

**Quality gates:**
- A release smoke test on the minified app drives the real UI:
  - create a vault;
  - lock it;
  - unlock it;
  - a wrong-PIN case that shows the attempts left.

  The minified-app test setup is proven first by a spike task.
- Compose UI tests for the screens; SDK unit tests with virtual time for every timing behavior.

## Capabilities

### New Capabilities
None. Creation, unlock, lockout, lock and the PIN screens belong to the existing `pin-and-unlock` capability.

### Modified Capabilities
- `pin-and-unlock`:
  - Creation records the policy KDF parameters instead of calibrating them.
  - New requirements for the screen driven by the vault state, the PIN screen flow, the lockout countdown screen and the minimal unrecoverable screen.
  - New requirement: a failed attempt is counted and persisted before the PIN is verified.
- `vault-crypto`:
  - New requirement for the attempts integrity key and the MAC it computes over the counter and the stored settings.
- `quality-gates`:
  - New requirement for the release smoke test on the minified app.
  - New requirement for UI tests of the screens.

## Impact

- **Code:**
  - `:vault-sdk`: new internal `keys` file, attempts, lockout, session and keypad components; public packages `com.kyuri.vault.setup`, `com.kyuri.vault.keypad`, `com.kyuri.vault.session`; `vault-sdk.api` updated.
  - `:app`: new screens, ViewModels, navigation, strings, UI tests.
- **Dependencies:**
  - `androidx.navigation3` runtime and UI, plus `lifecycle-viewmodel-navigation3`, in `:app`.
  - `androidx.lifecycle:lifecycle-process` in `:vault-sdk`, for the background check.
  - Compose UI test in `:app` androidTest.
  - Versions are verified on Google Maven during implementation.
- **Docs:**
  - `oss-sdk-api.md`: status rows, plus removing the "calibrates" wording.
  - `oss-local-database.md`: the `vault.keys` binary layout and `kyuri_vault_attempts_v1`.
  - `oss-requirements.md` and `oss-user-stories.md`: the calibration wording.
  - `oss-tech-stack.md`: navigation and the smoke test.
  - `traceability.md`.
- **Out of scope:**
  - biometric offer, biometric unlock and invalidation (HU-02, HU-03, HU-07);
  - the wipe toggle in settings and `ReAuthenticator`;
  - the database schema and entries (change 4);
  - backup import and full wipe actions (change 5);
  - the Security screen.
