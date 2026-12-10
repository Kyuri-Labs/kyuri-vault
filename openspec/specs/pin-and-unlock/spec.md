# pin-and-unlock Specification

## Purpose
Vault creation with a 6-digit PIN, the app's own shuffled keypad, unlock with PIN or biometrics, staggered lockout after failed attempts and automatic or manual lock. Covers epics E1 and E2: HU-01 to HU-07; RF-01 to RF-07, RF-03a, RF-03b, RF-28; RNF-02, RNF-03, RNF-04, RNF-18, RNF-23. API: `VaultSetup`, `PinKeypad`, `VaultSession` (docs/architecture/oss-sdk-api.md, sections 3.1 to 3.4).

## Requirements

### Requirement: Vault creation with a PIN
On first launch the SDK SHALL create the vault only for a non-trivial 6-digit PIN, repeated identically, with the non-recovery warning acknowledged. Creation SHALL generate the Vault Key, record the policy's Argon2id parameters (never lower ones, used by every later unlock), create the PIN key and the attempts integrity key, and write `vault.keys`, leaving the vault `Unlocked`. A cancelled or failed creation SHALL leave no key, file or database behind. (RF-01, HU-01, RNF-02)

#### Scenario: Successful creation
- **WHEN** the state is `NotCreated` and the user enters a valid PIN, repeats it identically and acknowledges the warning
- **THEN** `setup.create` returns `Success`, `vault.keys` exists and the state is `Unlocked`

#### Scenario: Policy parameters recorded
- **WHEN** a vault is created with the default policy
- **THEN** `vault.keys` records 65,536 KiB, 3 iterations and parallelism 1, and a later unlock derives with exactly those values

#### Scenario: Confirmation mismatch
- **WHEN** the confirmation differs from the PIN
- **THEN** `setup.create` returns `PinMismatch`, nothing is created and the app shows "El pin no coincide" ("PIN doesn't match") with a new keypad layout

#### Scenario: Warning not acknowledged
- **WHEN** `acknowledgedUnrecoverable` is false
- **THEN** `setup.create` returns `UnrecoverableNotAcknowledged` and nothing is created

#### Scenario: Vault already exists
- **WHEN** `setup.create` is called and the vault already exists
- **THEN** it returns `AlreadyCreated` and `vault.keys` is not modified

#### Scenario: Creation cancelled
- **WHEN** the caller is cancelled after the Keystore key was generated and before `vault.keys` was written
- **THEN** the Keystore keys are deleted, no `vault.keys` exists and the state is `NotCreated`

#### Scenario: Creation fails for lack of memory
- **WHEN** the Argon2id memory cannot be allocated during creation
- **THEN** `setup.create` returns `InsufficientMemory`, the Keystore keys are deleted, no `vault.keys` exists and the state is `NotCreated`

### Requirement: Trivial PIN rejection
The SDK SHALL reject as trivial a PIN with all six digits equal, an ascending or descending sequence, a repeated pattern or a PIN from the most-common list, reporting the reason. (RF-01, HU-01, HU-21)

#### Scenario: All digits equal
- **WHEN** 000000 is validated
- **THEN** `setup.validatePin` returns `Trivial(ALL_SAME)`

#### Scenario: Sequence
- **WHEN** 123456 or 654321 is validated
- **THEN** it returns `Trivial(SEQUENCE)`

#### Scenario: Repetition
- **WHEN** 121212 is validated
- **THEN** it returns `Trivial(REPETITION)`

#### Scenario: Incomplete PIN
- **WHEN** a PIN with fewer than 6 digits is validated
- **THEN** it returns `Incomplete`

### Requirement: Own keypad with shuffled layout
The SDK SHALL generate every keypad layout with `SecureRandom` and Fisher–Yates, placing digits 0–9 in ten positions, with a new layout on every appearance (app open, return from background, failed attempt and re-authentication). The app SHALL use its own keypad, SHALL NOT display the entered digits (only 6 dots), SHALL NOT leave keys highlighted and SHALL confirm with ✓. (RF-03a, RF-03b, HU-04)

#### Scenario: Valid layout
- **WHEN** `keypad.newLayout(SHUFFLED)` is requested
- **THEN** the layout contains each digit 0–9 exactly once

#### Scenario: Uniform distribution
- **WHEN** 100,000 layouts are generated from a fixed seed in a test
- **THEN** each digit falls in each position with a frequency close to 10 %

#### Scenario: Incomplete confirmation
- **WHEN** fewer than 6 digits have been entered
- **THEN** the ✓ key does not submit the PIN

### Requirement: Fixed keypad with TalkBack
When TalkBack is active the app SHALL request `KeypadMode.FIXED` and the SDK SHALL return the fixed layout. The security trade-off is documented in the threat model. (RNF-23, HU-04)

#### Scenario: Screen reader active
- **WHEN** TalkBack is active and the keypad appears
- **THEN** the digits are in fixed order

### Requirement: The PIN is never exposed as text
The PIN SHALL be handled as a `PinInput` over a buffer that is zeroed on close; it MUST NOT be turned into a `String`, stored or logged. (RNF-02, RNF-04, RNF-08)

#### Scenario: Safe toString
- **WHEN** a `PinInput` is printed
- **THEN** the output contains none of the entered digits

#### Scenario: Cleared on close
- **WHEN** a `PinInput` is closed
- **THEN** its buffer is all zeros

### Requirement: Unlock with PIN
The SDK SHALL derive the KEK with Argon2id (64 MiB, 3 iterations, p=1) combined with the Keystore HMAC secret, unwrap the Vault Key and move to `Unlocked` when the PIN is correct, resetting the failure counter. A wrong PIN SHALL return the attempts left before lockout. PIN unlock SHALL complete in under 1.5 s on a mid-range device. (RF-03, HU-04, RNF-02, RNF-18)

#### Scenario: Correct PIN
- **WHEN** the user enters the correct PIN and taps ✓
- **THEN** the state becomes `Unlocked` and the failure counter returns to 0

#### Scenario: Wrong PIN
- **WHEN** the PIN is wrong
- **THEN** `WrongPin` is returned with `attemptsBeforeLockout`, the app shows "PIN incorrecto" ("Wrong PIN"), clears the dots and shows a new layout

### Requirement: Staggered lockout after failed attempts
After 5 consecutive failures the SDK SHALL block attempts for 30 s, then 1 min, 5 min, 15 min and 1 h from the 9th failure on. The counter and the remaining wait SHALL persist in `vault.keys`, protected by a MAC with a Keystore key. If the MAC does not match, the maximum wait SHALL apply. (RF-04, HU-05)

#### Scenario: Fifth failure
- **WHEN** the 5th consecutive failure happens
- **THEN** the next attempt returns `LockedOut` with a 30 s remaining wait and the app disables the keypad with a countdown

#### Scenario: Increasing wait
- **WHEN** the user keeps failing after each wait
- **THEN** the waits are 1 min, 5 min, 15 min and 1 h

#### Scenario: Restart during the wait
- **WHEN** the app is closed and reopened during a wait
- **THEN** the wait is still in force with a remaining time no shorter than the real one

#### Scenario: Clock rollback
- **WHEN** the system time goes back during a wait
- **THEN** the wait does not end earlier than it would have without the change

#### Scenario: Tampered counter
- **WHEN** the attempts MAC in `vault.keys` does not match
- **THEN** the maximum wait applies

### Requirement: Optional wipe after 10 failures
If the user enabled it, the SDK SHALL wipe the whole vault on the 10th consecutive failure. The option SHALL be off by default and enabling it SHALL show a warning about data loss. (RF-28, HU-05)

#### Scenario: Option enabled
- **WHEN** the option is on and the 10th consecutive failure happens
- **THEN** `VaultWiped` is returned, the state becomes `NotCreated` and the app returns to creation

#### Scenario: Option disabled
- **WHEN** the option is off and the 10th failure happens
- **THEN** only the 1 h wait applies

#### Scenario: Off by default
- **WHEN** a vault is created and the option was never changed
- **THEN** `vault.keys` records the option as off and 10 failures never wipe the vault

### Requirement: Biometric unlock
If the device has strong (class 3) biometrics, the app SHALL offer enabling them after creating the vault, and the SDK SHALL wrap the Vault Key with `kyuri_vault_wrap_v1` (non-exportable, biometrics on every use, invalidated on enrollment change, StrongBox when available) and unlock with it in under 500 ms after the fingerprint is confirmed. (RF-02, RF-03, HU-02, HU-03, RNF-03, RNF-18)

#### Scenario: No strong biometrics
- **WHEN** the device has no class 3 biometrics
- **THEN** enabling biometrics is not offered

#### Scenario: Valid fingerprint
- **WHEN** biometrics are active and the user confirms their fingerprint
- **THEN** the state becomes `Unlocked`

#### Scenario: Dialog cancelled
- **WHEN** the user cancels the biometric dialog
- **THEN** they can unlock with the PIN

### Requirement: Invalidated biometrics
If the enrolled fingerprints or faces change, the SDK SHALL detect the key invalidation, delete the biometrics-wrapped Vault Key, expose `Locked.biometricInvalidated` and require the PIN; after unlocking, re-enabling SHALL be offered. (RF-07, HU-07)

#### Scenario: Fingerprint added
- **WHEN** a fingerprint was added in the system and the user tries biometric unlock
- **THEN** the app asks for the PIN explaining why, and offers to re-enable biometrics after a correct unlock

### Requirement: Automatic and manual lock
The SDK SHALL lock the vault:
- after the configured idle time (1 min by default);
- when the app stays in background longer than that time;
- when the user taps the lock button at the bottom of the Vault screen.

Locking SHALL zero the Vault Key and every key derived from it, close revealed secrets and cancel operations that use the keys. The app SHALL discard unsaved forms. (RF-05, RF-06, HU-06, RNF-04)

#### Scenario: Idle timeout
- **WHEN** the configured time passes without interaction
- **THEN** the state becomes `Locked`

#### Scenario: Default idle time
- **WHEN** no auto-lock time was ever configured and 1 min passes without interaction
- **THEN** the state becomes `Locked`, and not before 1 min

#### Scenario: Background timeout
- **WHEN** the app returns after being in background longer than the configured time
- **THEN** the vault is locked before any vault content is shown

#### Scenario: Short background stay
- **WHEN** the app returns after being in background for less than the configured time
- **THEN** the vault stays `Unlocked`

#### Scenario: Manual lock
- **WHEN** the user taps the lock button at the bottom of the Vault screen
- **THEN** the vault locks instantly and the unlock screen is shown

#### Scenario: Memory cleared
- **WHEN** the vault locks with a `RevealedSecret` and a `PinInput` open
- **THEN** both, the Vault Key and the database key are zeroed once the database is closed

### Requirement: Vault state machine
The SDK SHALL change `KyuriVault.state` only through the transitions in this requirement's scenarios:
- creation opens the vault;
- unlock;
- lock (manual, idle, background or too many attempts);
- wipe;
- the end of a wait;
- reset of an unrecoverable vault.

(RF-01, RF-03, RF-05, RF-27, RF-28, HU-01, HU-04, HU-06; review H01)

#### Scenario: Creation opens the vault
- **WHEN** `setup.create` succeeds in `NotCreated`
- **THEN** the state is `Unlocked`, so biometrics can be offered right away (HU-02)

#### Scenario: Unlock
- **WHEN** a correct PIN or a valid biometric is presented in `Locked`
- **THEN** the state is `Unlocked`

#### Scenario: Lock
- **WHEN** the vault is locked manually, by idle time, by background time or by too many attempts in `Unlocked`
- **THEN** the state is `Locked`

#### Scenario: Wipe attempt while locked
- **WHEN** the wipe attempt is reached with wipe enabled in `Locked`
- **THEN** the state is `NotCreated`

#### Scenario: Wipe while unlocked
- **WHEN** a full wipe completes, or the wipe attempt is reached during re-authentication, in `Unlocked`
- **THEN** the state is `NotCreated`

#### Scenario: Wait ends
- **WHEN** an active lockout wait ends while the state is `Locked`
- **THEN** the state emits `Locked` with no active wait and the countdown emits `null`

#### Scenario: Unrecoverable detected while locked
- **WHEN** an unlock attempt finds one of the unrecoverable cases
- **THEN** the state is `Unrecoverable` with that reason

### Requirement: Operations in the wrong state
An operation that is not valid in the current vault state SHALL leave the state unchanged and SHALL NOT count an attempt. (RF-01, RF-03, RF-05; review H01)

#### Scenario: Lock when not unlocked
- **WHEN** `session.lock()` is called in `NotCreated`, `Locked`, `Initializing` or `Unrecoverable`
- **THEN** nothing changes and no error is raised

#### Scenario: Unlock without a vault
- **WHEN** `unlockWithPin` is called in `NotCreated`, `Initializing` or `Unrecoverable`
- **THEN** it returns `Failure(InvalidState)` and no attempt is counted

#### Scenario: Unlock when already unlocked
- **WHEN** `unlockWithPin` is called in `Unlocked`
- **THEN** it returns `Success` without deriving keys or touching the counter

#### Scenario: Create when a vault exists
- **WHEN** `setup.create` is called in `Locked` or `Unlocked`
- **THEN** it returns `AlreadyCreated`

### Requirement: Initialization state
`KyuriVault.create` SHALL return without disk or Keystore access. The state SHALL start as `Initializing` while the SDK reads `vault.keys` and its preferences in the background, and then move to `NotCreated`, `Locked` or `Unrecoverable`. While `Initializing`, operations other than reading the state SHALL return `InvalidState`. (RNF-18, HU-01; review H02)

#### Scenario: Fresh install
- **WHEN** the vault is created on a device with no vault files
- **THEN** `state` first holds `Initializing` and then `NotCreated`

#### Scenario: Creation on the main thread
- **WHEN** `KyuriVault.create` is called on the main thread with StrictMode detecting disk access as fatal
- **THEN** it returns without any StrictMode violation

#### Scenario: Existing vault with an active wait
- **WHEN** the app starts while a lockout wait is still active
- **THEN** `state` moves from `Initializing` to `Locked` with the active wait

#### Scenario: Leftovers of an interrupted wipe
- **WHEN** the vault loads and finds a database or Keystore keys but no `vault.keys` and no recovery copy
- **THEN** it deletes the leftovers and the state is `NotCreated`

### Requirement: Unrecoverable vault
After trying the recovery copy of `vault.keys`, the SDK SHALL move to `Unrecoverable(reason)` when no PIN can ever open the vault: `KEYS_FILE_CORRUPTED`, `KEY_INVALIDATED` (Keystore PIN key lost) or `ATTEMPTS_MAC_UNVERIFIABLE` (attempts MAC key lost). A MAC mismatch with a working key, and transient errors, SHALL NOT lead there. (RF-26, RF-27; review H03)

#### Scenario: Keys file corrupted
- **WHEN** `vault.keys` and its recovery copy are both unreadable at start
- **THEN** the state is `Unrecoverable(KEYS_FILE_CORRUPTED)`

#### Scenario: PIN key lost
- **WHEN** the Keystore PIN key is missing at start
- **THEN** the state is `Unrecoverable(KEY_INVALIDATED)`

#### Scenario: MAC key lost
- **WHEN** the attempts MAC key is missing at start, so neither `vault.keys` nor its recovery copy can be verified
- **THEN** the state is `Unrecoverable(ATTEMPTS_MAC_UNVERIFIABLE)`

#### Scenario: MAC mismatch
- **WHEN** the attempts MAC does not match but its Keystore key works
- **THEN** the state is `Locked` with the maximum wait, not `Unrecoverable`

#### Scenario: Transient Keystore error
- **WHEN** the Keystore reports a temporary error while the vault loads
- **THEN** the state is `Locked`, the next operation returns `Storage` and nothing is destroyed

### Requirement: Reset of an unrecoverable vault
The only exit from `Unrecoverable` SHALL be `setup.resetUnrecoverable(confirmation)`. It is valid only there and requires the wipe's typed confirmation (`BORRAR`). It **permanently destroys** the database, `vault.keys` and the Keystore keys, then moves to `NotCreated`. The app SHALL warn about the destruction first, then offer restoring a backup or an empty vault. (RF-26, RF-27, HU-23, HU-24; review H03)

#### Scenario: Reset with the right confirmation
- **WHEN** `resetUnrecoverable("BORRAR")` is called in `Unrecoverable`
- **THEN** the database, `vault.keys` and Keystore keys are deleted and the state is `NotCreated`

#### Scenario: Reset with a wrong confirmation
- **WHEN** `resetUnrecoverable` is called with any other text
- **THEN** it returns `ConfirmationMismatch` and nothing is deleted

#### Scenario: Reset outside Unrecoverable
- **WHEN** `resetUnrecoverable("BORRAR")` is called in `Locked` or `Unlocked`
- **THEN** it returns `InvalidState` and nothing is deleted

#### Scenario: Restore after reset
- **WHEN** the user chooses to restore a backup after the reset
- **THEN** the app runs vault creation with a new PIN and then the import flow

### Requirement: Durable key file
`vault.keys` SHALL be replaced atomically on every write, so that an interrupted write leaves either the previous content or the new complete content. A previous valid copy SHALL be kept until the new content is durable. It SHALL be used if the current file cannot be read. (RF-04, RF-23, RNF-02; review H12)

#### Scenario: Interrupted write
- **WHEN** the process dies while the failure counter is being written
- **THEN** on restart `vault.keys` holds the previous or the new complete content, never a mix

#### Scenario: Recovery copy used
- **WHEN** the current `vault.keys` is corrupted and the recovery copy is valid
- **THEN** the vault loads from the recovery copy and the state is `Locked`

### Requirement: Lockout robust to reboots and time changes
The SDK SHALL measure the remaining lockout wait with a monotonic clock and persist it, so that restarting the app, rebooting the device or changing the system date or time never ends a wait earlier than the real remaining time. (RF-04, HU-05; review H05)

#### Scenario: Device reboot during the wait
- **WHEN** the device reboots 10 s into a 5 min wait
- **THEN** after the reboot attempts are still rejected and the remaining wait is at least 4 min 50 s

#### Scenario: System time moved forward
- **WHEN** the system time is moved forward by one day during a wait
- **THEN** the wait does not end earlier than it would have without the change

#### Scenario: System time moved back
- **WHEN** the system time is moved back by one day during a wait
- **THEN** the wait does not end earlier than it would have without the change

### Requirement: Interaction tracking
The app SHALL report user interaction to the SDK on touches and on text input, so that typing resets the idle timer. Reporting an interaction SHALL be cheap enough to call on every event. (RF-05, HU-06; review H19)

#### Scenario: Typing counts as interaction
- **WHEN** the user types in a note for longer than the idle time without touching the screen
- **THEN** the vault does not lock while typing continues

### Requirement: Lock check on return from background
When the app returns from background, the SDK SHALL compare the time spent in background with the auto-lock time before any vault content is shown. This SHALL work even if the system froze the process and no timer could run. (RF-06, HU-06; review H19)

#### Scenario: Frozen process
- **WHEN** the system froze the app's process in background for longer than the auto-lock time and the user returns
- **THEN** the vault is locked before any vault content is shown

### Requirement: Attempt counted before verification
Before checking a PIN, the SDK SHALL increment the failure counter and durably persist it, with its integrity MAC, in `vault.keys`. Only a successful verification SHALL reset it to 0. Ending the process during verification therefore never yields a free attempt. Concurrent unlock calls SHALL be verified one at a time. (RF-04, HU-05; review H12)

#### Scenario: Process killed during verification
- **WHEN** the process dies after a PIN was submitted and before the result was known
- **THEN** on restart the failure counter includes that attempt

#### Scenario: Correct PIN after failures
- **WHEN** three wrong PINs are followed by the correct one
- **THEN** the state is `Unlocked` and the stored failure counter is 0

#### Scenario: Concurrent attempts
- **WHEN** two unlock calls with wrong PINs are made at the same time
- **THEN** both are counted, one after the other, and the counter grows by 2

#### Scenario: Device locked during the attempt
- **WHEN** the Keystore refuses the PIN key during an unlock specifically because the device is locked
- **THEN** the result is `Failure(Locked)` and the counter is restored to its value before the attempt, since no PIN was checked

#### Scenario: Any other error keeps the attempt
- **WHEN** any other error happens after the counter was written (a transient Keystore or I/O error, insufficient memory, an unexpected exception or cancellation)
- **THEN** the attempt stays counted

### Requirement: Screen driven by the vault state
The app SHALL derive its top-level screen only from the vault state: `Initializing` a neutral splash, `NotCreated` the creation flow, `Locked` the unlock screen, `Unlocked` the vault, `Unrecoverable` the unrecoverable screen. No vault content SHALL be composed while the state is not `Unlocked`. (RF-01, RF-03, RF-05, HU-01, HU-04, HU-06)

#### Scenario: First launch
- **WHEN** the app starts on a device without a vault
- **THEN** it shows the splash while initializing and then "Ingresa PIN" ("Enter PIN")

#### Scenario: State drives the screen
- **WHEN** the vault locks while the vault screen is shown
- **THEN** the app shows the unlock screen and the vault screen is removed from the back stack

### Requirement: PIN screen flow
The creation flow SHALL be "Ingresa PIN" ("Enter PIN"), then "Confirma PIN" ("Confirm PIN"), then the non-recovery warning, which can only be accepted after ticking its confirmation. Every keypad appearance SHALL use a new layout. (RF-01, RF-03a, HU-01, HU-04)

#### Scenario: Trivial PIN entered
- **WHEN** the user completes a trivial PIN on "Ingresa PIN" and taps ✓
- **THEN** the app shows "PIN muy fácil de adivinar" ("PIN too easy to guess"), clears the dots, shows a new layout and stays on the same screen

#### Scenario: Mismatch returns to the first step
- **WHEN** the confirmation does not match
- **THEN** the app shows "El pin no coincide" ("PIN doesn't match"), discards both entries and returns to "Ingresa PIN" with a new layout

#### Scenario: Warning must be ticked
- **WHEN** the warning is shown and its confirmation is not ticked
- **THEN** the create button is disabled

#### Scenario: Back during creation
- **WHEN** the user presses back on "Confirma PIN" or on the warning
- **THEN** the entered PINs are discarded and the flow returns to "Ingresa PIN"

#### Scenario: Wrong PIN feedback
- **WHEN** an unlock returns `WrongPin`
- **THEN** the app shows "PIN incorrecto" ("Wrong PIN") with the attempts left before the wait, clears the dots and shows a new layout

### Requirement: Lockout countdown screen
While a lockout wait is active, the unlock screen SHALL disable the keypad and show the remaining time from `lockoutCountdown`, updated at least once per second. When the wait ends, it SHALL re-enable the keypad with a new layout. The countdown SHALL be readable by TalkBack without announcing every second. (RF-04, HU-05, RNF-21)

#### Scenario: Wait starts
- **WHEN** an unlock returns `LockedOut`
- **THEN** the keypad is disabled and the remaining time is shown

#### Scenario: Wait ends
- **WHEN** the countdown reaches zero
- **THEN** the keypad is enabled again with a new layout

#### Scenario: Reopened during a wait
- **WHEN** the app is reopened while a wait is active
- **THEN** the unlock screen starts disabled with the remaining time

### Requirement: Unrecoverable screen
In `Unrecoverable` the app SHALL explain, without technical details, that the vault on this device can no longer be opened, and SHALL offer "Borrar y empezar de nuevo" ("Erase and start over") and "Restaurar copia de seguridad" ("Restore backup"). Erase SHALL warn that the data is destroyed for good, require typing `BORRAR` and call `setup.resetUnrecoverable`. Restore SHALL open a "not available yet" destination until backup import exists. (RF-26, RF-27, HU-23, HU-24)

#### Scenario: Unrecoverable at start
- **WHEN** the state becomes `Unrecoverable`
- **THEN** the app shows the explanation and both options, and no keypad

#### Scenario: Erase with the typed confirmation
- **WHEN** the user picks erase, reads the warning and types `BORRAR`
- **THEN** the vault files and Keystore keys are deleted and the app shows "Ingresa PIN" ("Enter PIN")

#### Scenario: Erase without the exact confirmation
- **WHEN** the typed text is not exactly `BORRAR`
- **THEN** the erase button stays disabled and nothing is deleted

#### Scenario: Restore not yet available
- **WHEN** the user picks restore in this version
- **THEN** its destination explains that the action is not available yet, offers going back, and no file or key is deleted

### Requirement: Robust key file parsing
`vault.keys` SHALL start with a format identifier and version, and every variable-length field SHALL carry its length, checked against fixed limits. The file SHALL have a maximum size. Reading any content (random, truncated, oversized, with altered lengths or values) SHALL never throw: it SHALL yield either a valid record or "unreadable", which leads to the recovery copy and then to `Unrecoverable(KEYS_FILE_CORRUPTED)`. (RF-23, RNF-02; review H12)

#### Scenario: Random content
- **WHEN** the file holds random bytes of any length up to and beyond the maximum size
- **THEN** reading returns "unreadable" and no exception escapes

#### Scenario: Truncated file
- **WHEN** a valid file is truncated at every possible length
- **THEN** each truncation reads as "unreadable"

#### Scenario: Altered length or value
- **WHEN** a length prefix, the version, a code or a numeric field is changed to an out-of-range value
- **THEN** reading returns "unreadable"

#### Scenario: File larger than the maximum
- **WHEN** the file is larger than the maximum size
- **THEN** it is rejected without being read whole into memory
