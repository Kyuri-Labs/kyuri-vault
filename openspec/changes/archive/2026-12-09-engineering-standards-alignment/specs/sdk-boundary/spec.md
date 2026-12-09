## ADDED Requirements

### Requirement: No replaceable security dependencies in the public API
The SDK public API MUST NOT let the app replace the time source, the threads or dispatchers, or the randomness source the SDK uses to enforce its rules. Only SDK tests MAY substitute them, through internal declarations. (RNF-13; review H26)

#### Scenario: Public API inspection
- **WHEN** the SDK public API dump is inspected
- **THEN** no public declaration accepts or exposes a clock, a coroutine dispatcher or a random number generator

#### Scenario: Test substitution
- **WHEN** an SDK unit test needs a controlled clock
- **THEN** it builds the vault through an internal test entry point that the app module cannot call

## MODIFIED Requirements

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
