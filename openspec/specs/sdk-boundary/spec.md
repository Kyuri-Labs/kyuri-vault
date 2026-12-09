# sdk-boundary Specification

## Purpose
Keeps all security logic behind the `:vault-sdk` public API and makes the build reject any change that leaks internals, widens the API silently or gives the app its own crypto, database or network code; also sets the app's platform security baseline.

## Requirements

### Requirement: Two-module split
The project SHALL consist of a `:vault-sdk` Android library and an `:app` Android application, with `:app` depending on `:vault-sdk` only through its public API. (RNF-11)

#### Scenario: App uses the SDK entry point
- **WHEN** the app module is compiled
- **THEN** it obtains the vault only through the public `KyuriVault.create` entry point

#### Scenario: SDK does not depend on the app
- **WHEN** the dependency graph is inspected
- **THEN** `:vault-sdk` has no dependency on `:app`

### Requirement: Explicit public API
The SDK SHALL be compiled in strict explicit API mode, so every declaration needs an explicit visibility and public declarations need explicit return types; anything not meant for the app SHALL be `internal` and live under `com.kyuri.vault.internal`. (RNF-11, RNF-12)

#### Scenario: Missing visibility modifier
- **WHEN** an SDK declaration has no explicit visibility modifier
- **THEN** the build fails

### Requirement: Versioned API dump
The SDK public binary API SHALL be recorded in a versioned dump file under `vault-sdk/api/`, and the ABI check SHALL fail when the compiled public API differs from that file. (RNF-12)

#### Scenario: Undeclared API change
- **WHEN** a public SDK declaration is added, removed or changed without updating the API dump
- **THEN** the API check fails

#### Scenario: Declared API change
- **WHEN** the API dump is regenerated and committed together with the change
- **THEN** the API check passes

### Requirement: Initial vault state
`KyuriVault.create(context)` SHALL return a vault instance whose `state` holds `VaultState.Initializing` until the SDK has inspected the device. When no vault exists on the device, the state SHALL then become `VaultState.NotCreated`. (HU-01 precondition; review H02)

#### Scenario: Fresh install
- **WHEN** the app creates the vault on a device with no vault files
- **THEN** `state` holds `Initializing` first and then `NotCreated`

#### Scenario: App waits for initialization
- **WHEN** the app collects `state` right after creating the vault
- **THEN** it receives `Initializing` before any other value and shows no vault screen until a different state arrives

### Requirement: App has no crypto, database or network dependencies
The build SHALL fail if `:app` declares a direct dependency on a cryptographic, database or network library. Such libraries are reachable only transitively through `:vault-sdk`, as implementation details. They MUST NOT appear in public SDK signatures, so they are not on the app's compile classpath through the SDK API. (RNF-11; review H27)

#### Scenario: Forbidden dependency added to the app
- **WHEN** a dependency such as SQLCipher, Room, OkHttp, Bouncy Castle or argon2kt is declared in `:app`
- **THEN** the build fails naming the forbidden dependency

#### Scenario: Transitive dependency through the SDK
- **WHEN** such a library reaches the app only through `:vault-sdk`
- **THEN** the build passes

#### Scenario: No library type in the public API
- **WHEN** the SDK public API dump is inspected
- **THEN** no signature mentions an OkHttp, Room, SQLCipher, argon2kt or `javax.crypto` type

### Requirement: App cannot import SDK internals
Static analysis SHALL fail if any `:app` source file imports from `com.kyuri.vault.internal`. (RNF-11)

#### Scenario: Internal import
- **WHEN** an app source file imports `com.kyuri.vault.internal.*`
- **THEN** the lint stage fails

### Requirement: Screen capture blocked
Every app window SHALL set `FLAG_SECURE`, blocking screenshots, screen recording and the recents preview. (RNF-05)

#### Scenario: Screenshot attempt on the shell screen
- **WHEN** the user tries to take a screenshot of the app
- **THEN** the system blocks it

### Requirement: No system backup
The app SHALL declare `allowBackup="false"` and data extraction rules that exclude every domain from cloud backup and device transfer. (RNF-06)

#### Scenario: Manifest inspection
- **WHEN** the merged manifest is inspected
- **THEN** `allowBackup` is false and the data extraction rules exclude all domains

### Requirement: No network permission
The OSS app's merged manifest MUST NOT contain the `INTERNET` permission. In the OSS, SSL pinning is only an SDK library capability exercised by tests against MockWebServer; no app feature uses the network. (RNF-07, RNF-14)

#### Scenario: Clean app manifest
- **WHEN** the merged manifest of every app build variant is inspected
- **THEN** it contains no `android.permission.INTERNET`

#### Scenario: Permission added by a dependency
- **WHEN** a library or manifest change adds `android.permission.INTERNET` to the merged manifest
- **THEN** the build fails

### Requirement: Localized UI resources
All app texts SHALL live in string resources, Spanish in `values/` and English in `values-en/`, and every Spanish string SHALL have an English counterpart. (RNF-22)

#### Scenario: Missing translation
- **WHEN** a string exists in `values/` but not in `values-en/`
- **THEN** Android Lint fails

### Requirement: Supported platform levels
The SDK and app SHALL use minSdk 30 and target and compile against API 37. (RNF-20)

#### Scenario: Build configuration
- **WHEN** the merged manifests of both modules are inspected
- **THEN** minSdk is 30 and targetSdk is 37

### Requirement: No replaceable security dependencies in the public API
The SDK public API MUST NOT let the app replace the time source, the threads or dispatchers, or the randomness source the SDK uses to enforce its rules. Only SDK tests MAY substitute them, through internal declarations. (RNF-13; review H26)

#### Scenario: Public API inspection
- **WHEN** the SDK public API dump is inspected
- **THEN** no public declaration accepts or exposes a clock, a coroutine dispatcher or a random number generator

#### Scenario: Test substitution
- **WHEN** an SDK unit test needs a controlled clock
- **THEN** it builds the vault through an internal test entry point that the app module cannot call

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
