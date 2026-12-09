# sdk-concurrency Specification

## Purpose
Threading, mutual exclusion, cancellation, instance and timing guarantees of the `:vault-sdk` public API, so that the app can call it from the main thread and concurrent or cancelled calls never corrupt the vault, skip attempts or leak secrets.

## ADDED Requirements

### Requirement: Main-safe public API
Every public `suspend` function of the SDK SHALL be callable from the main thread without blocking it: disk, Keystore, database, key derivation and bulk encryption work SHALL run off the main thread inside the SDK. Public functions that are not `suspend` MUST NOT perform disk, Keystore, database or key derivation work. (RNF-18, RNF-11)

#### Scenario: Suspend call from the main thread
- **WHEN** an instrumented test calls each public `suspend` function from the main thread with StrictMode detecting disk reads, disk writes and slow calls as fatal
- **THEN** no StrictMode violation is raised by the SDK

#### Scenario: Non-suspend call
- **WHEN** a public non-`suspend` function such as `lock`, `onUserInteraction`, `validatePin` or `newLayout` is called from the main thread under the same StrictMode policy
- **THEN** it returns without any StrictMode violation

### Requirement: Serialized PIN verification
The SDK SHALL serialize every PIN verification (unlock, re-authentication and PIN change) and every update of the attempt state stored in `vault.keys`, so that concurrent calls behave as if made one after another. Each verification SHALL persist the incremented failure counter before checking the PIN and SHALL reset it only after a correct PIN. (RF-04, RNF-02; review H11)

#### Scenario: Two concurrent wrong unlocks
- **WHEN** two `unlockWithPin` calls with a wrong PIN run concurrently from 0 failures
- **THEN** the persisted failure counter is 2 and each call reports the attempts left after its own failure

#### Scenario: Unlock racing a re-authentication
- **WHEN** a PIN re-authentication and a PIN unlock run concurrently, both with a wrong PIN
- **THEN** both failures are counted

#### Scenario: Process killed during verification
- **WHEN** the process dies after a wrong PIN was submitted and before its result was returned
- **THEN** after restart the attempt is counted

#### Scenario: Correct PIN after failures
- **WHEN** a correct PIN is verified after 3 failures
- **THEN** the persisted counter is 0 only after the verification succeeded

### Requirement: One key derivation at a time
The SDK SHALL run at most one Argon2id derivation at a time across unlock, re-authentication, PIN change, export and import, and SHALL never lower the configured KDF parameters. If memory for a derivation cannot be allocated, the operation SHALL return `VaultError.InsufficientMemory` and leave the vault unchanged. (RNF-02, RF-25, RF-26; review H14)

#### Scenario: Import inspection during unlock
- **WHEN** `backup.inspect` is called while a PIN unlock is deriving its key
- **THEN** the inspection's derivation starts only after the unlock's derivation has finished

#### Scenario: Not enough memory
- **WHEN** the export key derivation cannot allocate its memory
- **THEN** `export` returns `Failure(InsufficientMemory)`, no file is written and the KDF parameters are unchanged

### Requirement: One vault instance per process
`KyuriVault.create` SHALL return the same instance for every call in a process, so that all locks, timers and counters act on a single vault. Passing a different `Context` of the same application SHALL NOT create a second instance. (RNF-11; review H20)

#### Scenario: Repeated creation
- **WHEN** `KyuriVault.create` is called twice in the same process
- **THEN** both calls return the same instance

#### Scenario: Activity context
- **WHEN** `KyuriVault.create` is called once with the application context and once with an activity context
- **THEN** both calls return the same instance and the activity is not retained

### Requirement: Cancellation
When the coroutine that called a public `suspend` function is cancelled, the SDK SHALL propagate the cancellation to the caller and MUST NOT turn it into a `VaultResult`, `UnlockResult` or `ReAuthResult`. Every secret buffer used by the operation SHALL be zeroed, and the operation SHALL leave no partial persistent state. (RNF-04, RNF-12; review H21)

#### Scenario: Caller cancelled
- **WHEN** the caller's coroutine is cancelled while `secrets.reveal` is decrypting
- **THEN** the call ends with a cancellation, not with a result, and the decrypted buffer is zeroed

#### Scenario: Cancelled unlock
- **WHEN** an `unlockWithPin` call is cancelled after the PIN was submitted
- **THEN** the attempt stays counted, the vault stays `Locked` and the derived key material is zeroed

### Requirement: Lock during an operation
When the vault locks while an operation that needs the vault keys is running, the operation SHALL stop, zero its buffers, leave no partial persistent state and return `Failure(VaultError.Locked)` (or `UnlockResult.Failure(VaultError.Locked)` for an unlock). An unlock that finishes after a lock was requested during it SHALL NOT leave the vault `Unlocked`. (RF-05, RF-06, RNF-04; review H15)

#### Scenario: Unlock racing a background lock
- **WHEN** the app goes to background and the vault is locked while a correct PIN unlock is still deriving its key
- **THEN** the unlock returns `Failure(Locked)`, the state is `Locked` and the Vault Key is zeroed

#### Scenario: Lock during export
- **WHEN** the vault locks while `backup.export` is writing
- **THEN** `export` returns `Failure(Locked)` and no file, partial or temporary, is left

#### Scenario: Lock during reveal
- **WHEN** the vault locks while `secrets.reveal` is running
- **THEN** `reveal` returns `Failure(Locked)` and no `RevealedSecret` is produced

### Requirement: Monotonic timing
Every expiry the SDK enforces (auto-lock, lockout waits, revealed secrets, re-authentication tokens and clipboard clearing) SHALL be measured with a monotonic time source while the process lives. Changing the system date or time SHALL neither shorten nor extend them. `Instant` values in the public API are informational only. (RF-04, RF-05, RF-15, RF-16; review H05)

#### Scenario: System time moved forward
- **WHEN** the system time is moved forward by one hour while a revealed secret is shown
- **THEN** the secret still closes 15 s after it was revealed

#### Scenario: Token after a time change
- **WHEN** the system time is moved back after a token was issued
- **THEN** the token still expires `authTokenTtl` after issue
