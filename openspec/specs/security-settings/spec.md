# security-settings Specification

## Purpose
Security screen: real encryption status, auto-lock and clipboard timeouts, PIN change, biometrics toggle and the wipe-after-failures option, all governed by a single `SecurityPolicy`. Covers HU-20, HU-21; RF-05, RF-16, RF-22, RF-23, RF-24, RF-28 and section 5.6 of the requirements; RNF-13, RNF-14. API: `SecurityPolicy`, `SecuritySettings`, `SecurityStatusProvider`, `PinnedHttpClientFactory` (docs/architecture/oss-sdk-api.md, sections 3.2, 3.8 and 3.11).

## Requirements

### Requirement: Single security policy
All security rules SHALL be defined in `SecurityPolicy` and enforced by the SDK in one place. The app MAY tighten them but MUST NOT relax them below `SecurityPolicy.MINIMUMS`. (RNF-13)

#### Scenario: Relaxed policy
- **WHEN** a `SecurityPolicy` is built with values below `MINIMUMS`
- **THEN** it throws `IllegalArgumentException`

### Requirement: Real security status
The SDK SHALL report where the key lives (StrongBox, TEE or software), whether biometrics are available and enabled, the auto-lock time, the cipher, the format version and the KDF parameters. The app SHALL NOT present TEE as an error. (RF-22, HU-20)

#### Scenario: Device without StrongBox
- **WHEN** the device has no StrongBox
- **THEN** `status.current()` reports `TEE` and the Security screen shows it as a normal state

### Requirement: Configurable timeouts
The user SHALL choose the auto-lock time (30 s, 1, 5 or 15 min; 1 min by default) and the clipboard clearing time (15, 30 or 60 s; 30 s by default), persisted by the SDK. (RF-05, RF-16, HU-20)

#### Scenario: Change auto-lock
- **WHEN** the user selects 5 minutes
- **THEN** `preferences.autoLock` becomes `MINUTES_5` and the idle timer uses it

### Requirement: PIN change
The SDK SHALL change the PIN after re-authentication with the current PIN or biometrics (`CHANGE_PIN`), applying the trivial PIN rules, re-wrapping only the Vault Key with a new salt, without re-encrypting entries, in under 2 s. (RF-23, HU-21)

#### Scenario: Successful change
- **WHEN** a valid new PIN is entered twice with a valid token
- **THEN** the new PIN unlocks the vault and the old one no longer does

#### Scenario: Forgotten PIN with biometrics
- **WHEN** the user authenticates only with biometrics
- **THEN** they can set a new PIN

#### Scenario: Trivial new PIN
- **WHEN** the new PIN is trivial
- **THEN** `changePin` returns `WeakPin` and the PIN does not change

### Requirement: Biometrics toggle
The user SHALL enable or disable biometrics after authenticating (`TOGGLE_BIOMETRIC`). Disabling SHALL delete the Keystore key and its wrapped Vault Key; enabling SHALL follow the HU-02 flow. (RF-24, HU-21)

#### Scenario: Disable biometrics
- **WHEN** biometrics are disabled with a valid token
- **THEN** `kyuri_vault_wrap_v1` and `vk_wrapped_by_biometric` are deleted

### Requirement: Wipe-after-failures option
Enabling or disabling the wipe after 10 failures SHALL require a `TOGGLE_WIPE_ON_FAILURES` token, and enabling it SHALL show a data loss warning. (RF-28)

#### Scenario: Toggle without token
- **WHEN** `setWipeOnFailures` is called with an invalid token
- **THEN** it returns `AuthTokenInvalid` and the setting does not change

### Requirement: SSL pinning demonstration
The SDK SHALL provide `PinnedHttpClientFactory` with a primary and a backup pin. In the OSS this is only a library capability, exercised exclusively by tests against MockWebServer; no app feature uses it and the app MUST NOT request the `INTERNET` permission. The Security screen row is informational. (RNF-07, RNF-14)

#### Scenario: Pin mismatch
- **WHEN** the test server presents a certificate matching neither pin
- **THEN** the connection fails

#### Scenario: Backup pin
- **WHEN** the server presents a certificate matching only the backup pin
- **THEN** the connection succeeds
