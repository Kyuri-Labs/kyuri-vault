## MODIFIED Requirements

### Requirement: Configurable timeouts
The user SHALL choose the auto-lock time (30 s, 1, 5 or 15 min; 1 min by default) and the clipboard clearing time (15, 30 or 60 s; 30 s by default). The SDK SHALL persist both in `vault.keys` under the attempts MAC and SHALL load them before the vault leaves `Initializing`. If the MAC does not match, the maximum lockout wait SHALL apply and both settings SHALL fall back to the policy defaults. (RF-05, RF-16, HU-20; review H08)

#### Scenario: Change auto-lock
- **WHEN** the user selects 5 minutes
- **THEN** `preferences.autoLock` becomes `MINUTES_5` and the idle timer uses it

#### Scenario: Setting survives restart
- **WHEN** the user selected a 15 s clipboard time and the app restarts
- **THEN** `preferences.clipboardTimeout` is `SECONDS_15` once the state leaves `Initializing`

#### Scenario: Edited settings
- **WHEN** the stored auto-lock time is changed outside the SDK
- **THEN** the MAC does not match, the maximum wait applies and the auto-lock time is the policy default

### Requirement: PIN change
The SDK SHALL change the PIN after re-authentication with the current PIN or biometrics (`CHANGE_PIN`). It SHALL apply the trivial PIN rules and re-wrap only the Vault Key with a new salt, without re-encrypting entries, in under 2 s. The change SHALL be atomic: if it is cancelled or fails, the old PIN SHALL keep working and the new one SHALL NOT. (RF-23, HU-21; review H21)

#### Scenario: Successful change
- **WHEN** a valid new PIN is entered twice with a valid token
- **THEN** the new PIN unlocks the vault and the old one no longer does

#### Scenario: Forgotten PIN with biometrics
- **WHEN** the user authenticates only with biometrics
- **THEN** they can set a new PIN

#### Scenario: Trivial new PIN
- **WHEN** the new PIN is trivial
- **THEN** `changePin` returns `WeakPin` and the PIN does not change

#### Scenario: Change cancelled
- **WHEN** the caller is cancelled while the Vault Key is being re-wrapped
- **THEN** the old PIN still unlocks the vault and the new PIN does not

### Requirement: SSL pinning demonstration
The SDK SHALL contain an internal HTTP client factory with a primary and a backup certificate pin. In the OSS it is an internal library capability exercised only by SDK tests against MockWebServer. It is not part of the public API, so no network library type appears in a public signature. No app feature uses the network and the app MUST NOT request the `INTERNET` permission. The Security screen row is informational. (RNF-07, RNF-14; review H27)

#### Scenario: Pin mismatch
- **WHEN** the test server presents a certificate matching neither pin
- **THEN** the connection fails

#### Scenario: Backup pin
- **WHEN** the server presents a certificate matching only the backup pin
- **THEN** the connection succeeds

#### Scenario: Not reachable from the app
- **WHEN** the SDK public API dump is inspected
- **THEN** it contains no HTTP client factory and no OkHttp type
