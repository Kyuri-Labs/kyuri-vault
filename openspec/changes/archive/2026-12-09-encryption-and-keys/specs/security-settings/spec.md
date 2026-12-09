## MODIFIED Requirements

### Requirement: Single security policy
All security rules SHALL be defined in `SecurityPolicy` and enforced by the SDK in one place. The app MAY tighten them but MUST NOT relax them below `SecurityPolicy.MINIMUMS`, which equals `SecurityPolicy.DEFAULT`. Building a policy that relaxes any rule SHALL throw `IllegalArgumentException` naming the field, never its value. (RNF-13)

#### Scenario: Relaxed policy
- **WHEN** a `SecurityPolicy` is built with values below `MINIMUMS`
- **THEN** it throws `IllegalArgumentException`

#### Scenario: Limits accepted
- **WHEN** a `SecurityPolicy` is built with every value exactly at its minimum
- **THEN** it is accepted and equals `SecurityPolicy.DEFAULT`

## ADDED Requirements

### Requirement: Key derivation limits in the policy
`SecurityPolicy` SHALL reject a PIN derivation (`kdf`) with less than 65 536 KiB of memory, fewer than 3 iterations or parallelism below 1, and an export derivation (`exportKdf`) with less than 262 144 KiB, fewer than 4 iterations, parallelism below 1 or less memory than `kdf`. (RNF-02, RNF-13, RF-25)

#### Scenario: Weaker PIN derivation
- **WHEN** a `SecurityPolicy` is built with `kdf` memory of 32 768 KiB or 2 iterations
- **THEN** it throws `IllegalArgumentException` and no vault can use those parameters

#### Scenario: Export derivation cheaper than the PIN's
- **WHEN** a `SecurityPolicy` is built with an `exportKdf` whose memory is lower than that of `kdf`
- **THEN** it throws `IllegalArgumentException`

#### Scenario: Stricter derivation
- **WHEN** a `SecurityPolicy` is built with `kdf` memory of 131 072 KiB and 4 iterations
- **THEN** it is accepted and the SDK derives with those values

### Requirement: Attempt and timing limits in the policy
`SecurityPolicy` SHALL accept only: `pinLength` exactly 6; `freeAttempts` from 1 to 5; a `lockoutSchedule` as long as the default with each wait at least the default one; `wipeAtAttempt` above `freeAttempts` and at most 10; `revealDuration` and `authTokenTtl` above zero and at most the default; `minExportPasswordLength` at least 12. `defaultAutoLock` and `defaultClipboardTimeout` MAY take any value of their enum, because the user can choose any of them. (RNF-13, RF-04, RF-15)

#### Scenario: More free attempts
- **WHEN** a `SecurityPolicy` is built with 6 free attempts
- **THEN** it throws `IllegalArgumentException`

#### Scenario: Shorter lockout wait
- **WHEN** a `SecurityPolicy` is built with a first lockout wait of 10 seconds
- **THEN** it throws `IllegalArgumentException`

#### Scenario: Fewer free attempts
- **WHEN** a `SecurityPolicy` is built with 3 free attempts
- **THEN** it is accepted

#### Scenario: Short export password
- **WHEN** a `SecurityPolicy` is built with `minExportPasswordLength` of 8
- **THEN** it throws `IllegalArgumentException`
