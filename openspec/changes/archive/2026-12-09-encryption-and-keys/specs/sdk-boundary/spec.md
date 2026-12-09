## ADDED Requirements

### Requirement: Typed results for fallible operations
Every public SDK operation that can fail for a reason outside the caller's control (input, storage, Keystore, integrity, memory, state) SHALL report it as a `VaultResult.Failure` with a `VaultError`, or as its own `sealed` result type, and MUST NOT throw for it. Exceptions SHALL be thrown only for programming errors, such as invalid configuration or use of a closed secret. Cancellation is not a failure and always propagates. (RNF-12)

#### Scenario: Integrity failure is returned
- **WHEN** decrypting stored data fails its integrity check
- **THEN** the operation returns `Failure(IntegrityFailure)` and no exception reaches the caller

#### Scenario: Programming error
- **WHEN** a `SecretValue` is read after being closed
- **THEN** `IllegalStateException` is thrown, because the caller broke the contract

### Requirement: Errors reveal nothing
No `VaultError`, and no exception the SDK throws, SHALL carry a message, cause or field that reveals key material, PIN digits, plaintext or an internal detail such as a file path or Keystore alias. (RNF-08, RNF-12)

#### Scenario: Errors carry no secrets
- **WHEN** any `VaultError` value is converted to text
- **THEN** the text contains only the error name and its public fields, never key material, PIN digits or plaintext

#### Scenario: Exception from a closed secret
- **WHEN** reading a closed `SecretValue` throws `IllegalStateException`
- **THEN** its message and cause contain no characters of the secret

### Requirement: Fixed vault configuration
`KyuriVault.create` SHALL accept a `VaultConfig` (security policy and database name, default `VaultConfig()`). The first call fixes it for the process. A later call with an equal configuration SHALL return the same instance; one with a different configuration SHALL throw `IllegalStateException`, a programming error, and leave the instance unchanged. (RNF-11, RNF-13; review H20)

#### Scenario: Same configuration
- **WHEN** `create` is called twice with equal configurations
- **THEN** both calls return the same instance

#### Scenario: Different configuration
- **WHEN** `create` is called with a configuration that differs from the first one
- **THEN** it throws `IllegalStateException` and the first instance keeps its configuration

#### Scenario: Equal but distinct objects
- **WHEN** `create` is called again with a new `VaultConfig` built with the same policy values and database name
- **THEN** the configurations are equal, have the same hash code, and the call returns the same instance

#### Scenario: One field differs
- **WHEN** a second configuration differs only in one lockout wait or only in the database name
- **THEN** the configurations are not equal and `create` throws `IllegalStateException`

#### Scenario: Default configuration
- **WHEN** `create` is called without a configuration
- **THEN** the vault uses `SecurityPolicy.DEFAULT` and the database name `kyuri_vault.db`

### Requirement: Structural configuration equality
Two `VaultConfig` values SHALL be equal, with equal hash codes, exactly when all their public fields are equal, compared structurally: the policy field by field, nested parameters field by field and lists element by element. (RNF-13)

#### Scenario: Built twice from the same values
- **WHEN** two `VaultConfig` objects are built separately from the same policy values and database name
- **THEN** they are equal and have the same hash code

#### Scenario: Nested field differs
- **WHEN** two configurations differ only in the `kdf` iterations
- **THEN** they are not equal

### Requirement: No key material in public signatures
No public SDK declaration SHALL accept or return raw key material or cryptographic objects: `ByteArray`, `java.security.Key` and its subtypes, `javax.crypto.Cipher`, `Mac` or `KeyStore` entries, or types of the encryption, KDF or database libraries. Secrets cross the boundary only as `SecretValue`. (RNF-11, RNF-04)

#### Scenario: Public API inspection
- **WHEN** the SDK public API dump is inspected
- **THEN** no signature mentions `[B`, `java/security/`, `javax/crypto/`, argon2kt, SQLCipher or `androidx/sqlite` types
