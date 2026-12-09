---
name: design-patterns
description: Catalog of the design patterns Kyuri Vault uses, where each one lives and when NOT to use it — Facade, state machine, typed Result, Repository, Strategy, Factory, config data classes, value objects, single-use resources, and MVVM with UDF in the app — plus the anti-patterns to reject. Use it when designing an OpenSpec proposal, adding a class or abstraction, or reviewing a diff that introduces an interface, layer, singleton or new type.
---

# Design patterns in Kyuri Vault

Rule: a pattern is justified only by a concrete problem of this project. Name the problem in the proposal or the KDoc. If you cannot, do not add the pattern.

## SDK patterns

| Pattern | Where | Problem it solves | Do NOT use it for |
|---|---|---|---|
| **Facade** | `KyuriVault` (entry point exposing `state` and sub-components) | The app needs one stable object; all internals stay behind it | Adding logic to the facade itself: it only wires components |
| **State machine** | `VaultState` (`Initializing`, `NotCreated`, `Locked`, `Unlocked`, `Unrecoverable`) | Every security rule depends on the vault state; illegal transitions must be impossible | Screen navigation state (that belongs to the app) |
| **Typed result** | `VaultResult`/`VaultError`, `UnlockResult`, `ReAuthResult` (sealed) | Expected failures (wrong PIN, lockout, integrity) must be handled exhaustively and carry no internal details | Programming errors: those throw (`IllegalArgumentException`, `IllegalStateException`) |
| **Repository** | `EntryRepository` over Room DAOs | Hides entities, encryption and transactions; the app sees domain models | Wrapping a single DAO call with no mapping or rule |
| **Strategy** | `KdfParams` (PIN vs export), `SecurityPolicy`, internal `Argon2Engine` (argon2kt, Bouncy Castle as plan B), `VaultClock` | Interchangeable algorithms or rules chosen by configuration or tests | Variation that does not exist yet |
| **Factory** | `KyuriVault.create`, `PinnedHttpClientFactory`, `ShuffledLayoutFactory` | Construction needs hidden wiring or validated inputs | Classes with a public constructor that is already enough |
| **Config data class with defaults** | `VaultConfig`, `SecurityPolicy`, `PasswordOptions`, `PassphraseOptions` | Many optional parameters with safe defaults; validation in `init` | Secret-holding types (`data class` generates `toString`, `copy`, `equals`) |
| **Value object** | `EntryId` (`@JvmInline value class`), `SecretValue`, `PinInput`, `SecretRef` | Prevents mixing raw strings and arrays; secret types control their memory | Wrapping every `String` "just in case" |
| **Single-use resource** | `AuthToken` (consumed once), `SecretValue`/`PinInput`/`RevealedSecret`/`BackupPreview` (`AutoCloseable`, `use {}`) | Secrets and authorizations must have a bounded lifetime | Non-sensitive data |

### Notes per pattern

- **State machine.** Transitions are explicit functions in one internal class (e.g. `VaultStateMachine`), not scattered `_state.value = ...`. Each allowed transition has a test, and so does each forbidden one (e.g. `unlock` while `NotCreated`).
- **Typed result.** `CancellationException` is never a `VaultResult`. Keep one `VaultError` hierarchy; do not create a sealed error type per function unless the caller must handle a case that only exists there (as `UnlockResult.VaultWiped`).
- **Repository.** No generic `Repository<T>`; no repository for things that are not collections (settings are not a repository).
- **Strategy.** An interface with one implementation is allowed only if a test or a documented plan B swaps it (`Argon2Engine`, `VaultClock`, `VaultDispatchers`).
- **Single-use resource.** Ownership is explicit: the SDK **borrows** `SecretValue`/`PinInput` arguments (does not close them); the caller closes them. Exception: `SecretValue.wrap(chars)` consumes and zeroes `chars`. Closing twice is a no-op; using after close throws `IllegalStateException`.

## App patterns

- **MVVM with UDF.** One `@HiltViewModel` per screen exposing `StateFlow<XxxUiState>` (immutable `data class` or sealed interface) and functions for events (`onDigit(d)`, `onConfirm()`). One-off effects (navigate, show snackbar) go through the state (consumed flags) or a `Channel` collected with lifecycle; never `SharedFlow(replay = 1)`.
- **State hoisting.** `XxxRoute(viewModel)` collects state and passes it to a stateless `XxxScreen(state, onEvent...)` that previews and tests can drive.
- The ViewModel calls the SDK directly. There is no domain layer in `:app`: the SDK is the domain.

## Anti-patterns (reject in review)

- **Service locator**: `KyuriVault.instance`, `ServiceLocator.get<T>()`, `EntryPointAccessors` inside ViewModels. Use constructor injection (Hilt in the app, internal constructors in the SDK).
- **Singletons with mutable global state**: `object` holding keys, sessions, caches or flows. The single vault instance is owned by Hilt (`@Singleton`) in the app and by `DefaultKyuriVault` inside the SDK.
- **Empty use-case layers**: `GetEntriesUseCase(repo) { operator fun invoke() = repo.observe() }`. Add a use case only when it combines several SDK calls with logic that has its own tests.
- **Speculative abstractions**: interfaces, mappers or modules "for the Store version" or "for sync". The OSS is the scope.
- **Exceptions for expected outcomes**: throwing on wrong PIN, lockout or validation errors.
- **Data classes for secrets**: generated `toString`/`copy` leak or alias buffers.
