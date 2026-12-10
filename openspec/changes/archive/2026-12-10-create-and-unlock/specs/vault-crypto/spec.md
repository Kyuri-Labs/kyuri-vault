## ADDED Requirements

### Requirement: Attempts integrity key
The SDK SHALL protect the failure counter, the remaining lockout wait, the wipe option and the stored timeouts in `vault.keys` with an HMAC-SHA256 under a dedicated, non-exportable Keystore key, separate from the PIN key and usable while the device is locked. The MAC SHALL cover a fixed, versioned, injective encoding of those fields and SHALL be compared in constant time. (RF-04, RF-28, HU-05)

#### Scenario: Unchanged file
- **WHEN** `vault.keys` is read back as it was written
- **THEN** the MAC verifies

#### Scenario: One field edited
- **WHEN** any one of the counter, the remaining wait, the wipe option or a stored timeout is changed in the file
- **THEN** the MAC does not verify and the maximum wait applies

#### Scenario: Checkpoint with the screen off
- **WHEN** the remaining wait is checkpointed while the device is locked
- **THEN** the MAC is computed and the write succeeds

#### Scenario: Key separation
- **WHEN** the attempts key and the PIN key are inspected in the Keystore
- **THEN** they are two distinct, non-exportable keys

#### Scenario: Key missing
- **WHEN** the attempts key is missing at start
- **THEN** the MAC cannot be computed and the vault is `Unrecoverable(ATTEMPTS_MAC_UNVERIFIABLE)`
