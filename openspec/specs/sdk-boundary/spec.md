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
`KyuriVault.create(context)` SHALL return a vault instance whose `state` emits `VaultState.NotCreated` while no vault exists on the device. (HU-01 precondition)

#### Scenario: Fresh install
- **WHEN** the app creates the vault on a device with no vault files
- **THEN** `state.value` is `VaultState.NotCreated`

### Requirement: App has no crypto, database or network dependencies
The build SHALL fail if `:app` declares a direct dependency on a cryptographic, database or network library; such libraries are reachable only transitively through `:vault-sdk`. (RNF-11)

#### Scenario: Forbidden dependency added to the app
- **WHEN** a dependency such as SQLCipher, Room, OkHttp, Bouncy Castle or argon2kt is declared in `:app`
- **THEN** the build fails naming the forbidden dependency

#### Scenario: Transitive dependency through the SDK
- **WHEN** such a library reaches the app only through `:vault-sdk`
- **THEN** the build passes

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
