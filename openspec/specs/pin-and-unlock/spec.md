# pin-and-unlock Specification

## Purpose
Vault creation with a 6-digit PIN, the app's own shuffled keypad, unlock with PIN or biometrics, staggered lockout after failed attempts and automatic or manual lock. Covers epics E1 and E2: HU-01 to HU-07; RF-01 to RF-07, RF-03a, RF-03b, RF-28; RNF-02, RNF-03, RNF-04, RNF-18, RNF-23. API: `VaultSetup`, `PinKeypad`, `VaultSession` (docs/architecture/oss-sdk-api.md, sections 3.1 to 3.4).

## Requirements

### Requirement: Vault creation with a PIN
On first launch the SDK SHALL create the vault only when the user enters a non-trivial 6-digit PIN, repeats it identically and acknowledges that it cannot be recovered. Creation SHALL generate the Vault Key, calibrate Argon2id, create the `kyuri_vault_pin_v1` Keystore HMAC key and write `vault.keys`. (RF-01, HU-01, RNF-02)

#### Scenario: Successful creation
- **WHEN** the state is `NotCreated` and the user enters a valid PIN, repeats it identically and acknowledges the warning
- **THEN** `setup.create` returns `Success`, `vault.keys` exists and the state is no longer `NotCreated`

#### Scenario: Confirmation mismatch
- **WHEN** the confirmation differs from the PIN
- **THEN** `setup.create` returns `PinMismatch`, nothing is created and the app shows "El pin no coincide" ("PIN doesn't match") with a new keypad layout

#### Scenario: Warning not acknowledged
- **WHEN** `acknowledgedUnrecoverable` is false
- **THEN** `setup.create` returns `UnrecoverableNotAcknowledged` and nothing is created

#### Scenario: Vault already exists
- **WHEN** `setup.create` is called and the vault already exists
- **THEN** it returns `AlreadyCreated` and `vault.keys` is not modified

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
After 5 consecutive failures the SDK SHALL block attempts for 30 s, then 1 min, 5 min, 15 min and 1 h from the 9th failure on. The counter and `lockout_until` SHALL persist in `vault.keys` protected by a MAC with a Keystore key; if the MAC does not match the maximum wait SHALL apply. The wait SHALL survive app restarts, device reboots and system clock rollbacks. (RF-04, HU-05)

#### Scenario: Fifth failure
- **WHEN** the 5th consecutive failure happens
- **THEN** the next attempt returns `LockedOut` with a 30 s wait and the app disables the keypad with a countdown

#### Scenario: Increasing wait
- **WHEN** the user keeps failing after each wait
- **THEN** the waits are 1 min, 5 min, 15 min and 1 h

#### Scenario: Restart during the wait
- **WHEN** the app is closed or the device reboots during a wait
- **THEN** the wait is still in force afterwards

#### Scenario: Clock rollback
- **WHEN** the system time goes back during a wait
- **THEN** the longest wait is kept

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
The SDK SHALL lock the vault after the configured idle time (1 min by default), when the app stays in background longer than that time, and when the user taps the lock button at the bottom of the Vault screen. Locking SHALL zero the Vault Key and close revealed secrets; the app SHALL discard unsaved forms. (RF-05, RF-06, HU-06, RNF-04)

#### Scenario: Idle timeout
- **WHEN** the configured time passes without interaction
- **THEN** the state becomes `Locked`

#### Scenario: Background timeout
- **WHEN** the app returns after being in background longer than the configured time
- **THEN** the vault is locked

#### Scenario: Manual lock
- **WHEN** the user taps the lock button
- **THEN** the vault locks instantly

#### Scenario: Memory cleared
- **WHEN** the vault locks with a `RevealedSecret` and a `PinInput` open
- **THEN** both and the Vault Key are zeroed
