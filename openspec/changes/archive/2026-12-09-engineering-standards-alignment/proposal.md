# Proposal

## Why

The review in `review.md` checked the specs, the SDK API catalog and the foundation code against the new "Engineering standards" of `CLAUDE.md`. It found gaps that would turn into security bugs or data loss once the vault is built:

- the vault state machine is not specified;
- PIN attempts can race;
- `vault.keys` is not written atomically;
- the SDK can lock while an operation is in flight;
- cancellation is not covered;
- the time source can be swapped by the app;
- the clipboard design ignores Android 10+ restrictions.

Fixing them now, before change 2 writes the first cryptographic code, keeps every later change aligned from its first line.

## What Changes

- New capability `sdk-concurrency`:
  - main-safe public API;
  - serialized PIN verification, with the attempt counter persisted before verification;
  - one key derivation at a time and a typed out-of-memory error;
  - one vault instance per process;
  - cancellation semantics;
  - behavior when the vault locks during an operation;
  - monotonic timing.
- Vault state machine with an explicit transition table, and two new states:
  - `Initializing` (initial value while the SDK loads, so `create` does no I/O);
  - `Unrecoverable`, with defined entry cases and a destructive exit `VaultSetup.resetUnrecoverable(confirmation)` that requires the same typed confirmation as the wipe (`BORRAR`).
- Durable `vault.keys`: atomic writes with recovery from the previous copy.
- Lockout timing that a device reboot or a system time change cannot shorten.
- Re-authentication outcomes:
  - reaching the lockout locks the vault;
  - the wipe attempt returns `VaultWiped`;
  - tokens are consumed atomically and invalidated on lock.
- Clipboard behavior, verified against Android 10+ restrictions:
  - one active copy;
  - sensitive flag;
  - cleared on lock;
  - blind clearing without window focus only while the SDK's own copy timer is still running;
  - recovery after process death.
- Secret handling contracts:
  - `SecretValue` thread safety and use-after-close;
  - argument ownership (the SDK borrows, the caller closes);
  - safe `toString()` of drafts;
  - Compose secret fields as an accepted, mitigated limitation.
- Preferences persisted under the attempts MAC; lists stop reading the database on lock; idle timer fed by text input.
- Public API changes (target catalog in `docs/architecture/oss-sdk-api.md`, updated by this change):
  - **BREAKING:** biometric request functions and `generatePassphrase` become `suspend`.
  - **BREAKING:** `EntryDraft` subtypes stop being `data class`es.
  - **BREAKING:** `SecretValue.useChars` stops being `inline`.
  - **BREAKING:** `VaultConfig.clock`, `VaultClock` and `PinnedHttpClientFactory` become internal.
  - **BREAKING:** `Lockout.until` and `LockedOut.until` (`Instant`) are replaced by remaining durations.
  - Added: `VaultError.InsufficientMemory`, `VaultError.InvalidState`, `ReAuthResult.VaultWiped`, `attemptsBeforeWipe`, `LockReason.TOO_MANY_ATTEMPTS`, `VaultState.Initializing`, `VaultState.Unrecoverable`, `UnrecoverableReason`.

  Only `VaultState.Initializing` reaches the `.api` dump in this change; the rest affects declarations that are not implemented yet.
- Tooling:
  - detekt runs its type-resolution tasks (`detektMain`, `detektTest`) in CI and `verifyLocal`;
  - it enables rules that enforce injected dispatchers, no `GlobalScope`, no swallowed cancellation, and no logging or `runBlocking` in SDK code.
- Code in this change:
  - the detekt configuration and tasks;
  - `VaultState.Initializing` with an asynchronous initial load;
  - single-instance `KyuriVault.create`;
  - the regenerated API dump.

  Everything else is specified here and implemented by the change that builds each component.
- R8 with keep rules for argon2kt and SQLCipher, and tests on a release build, move from change 5 to change 2 (recorded in `oss-tech-stack.md` §10; specified by change 2).

## Capabilities

### New Capabilities
- `sdk-concurrency`: threading, mutual exclusion, cancellation, instance and timing guarantees of the SDK public API.

### Modified Capabilities
- `pin-and-unlock`:
  - vault state machine, `Initializing` and `Unrecoverable` states;
  - durable key file;
  - creation cancellation and the post-creation state;
  - lockout timing robust to reboots and time changes;
  - lock behavior (text input, frozen processes, key zeroing).
- `secrets-and-clipboard`:
  - re-authentication lockout and wipe outcomes, atomic token use;
  - clipboard design;
  - secret value thread safety and ownership;
  - Compose secret fields.
- `entries`: lists stop reading the database while locked.
- `security-settings`:
  - preferences persisted under the MAC;
  - PIN change atomic under cancellation;
  - SSL pinning becomes an internal capability.
- `backup-and-wipe`: export and import under cancellation and lock; the wipe cannot be cancelled once started.
- `sdk-boundary`:
  - initial state `Initializing`;
  - no replaceable time source or execution context in the public API;
  - no network library type in public signatures.
- `quality-gates`: static analysis with type resolution and the coroutine, logging and blocking rules.

## Impact

- **Docs:**
  - `docs/architecture/oss-sdk-api.md` (target catalog, boundary rules, internal components, contract tests, implementation status);
  - `docs/architecture/oss-local-database.md` (`vault.keys` fields, atomic write, SQLCipher raw key);
  - `docs/architecture/oss-tech-stack.md` (R8 in change 2, packages);
  - `docs/product/traceability.md`;
  - the skills `android-security-review` and `kotlin-coroutines` (clipboard rule).
- **Code:**
  - `vault-sdk` (`VaultState`, `KyuriVault.create`, internal initialization, `vault-sdk.api`);
  - `app` (`MainActivity` handles `Initializing`);
  - `config/detekt/*.yml`;
  - root `verifyLocal`;
  - `.github/workflows/ci.yml`.
- **Dependencies:** none added. The app still declares no crypto, database or network dependency, and loses OkHttp from its compile classpath in the target design.
- **Closed decisions:** none changed. The key hierarchy, KDF parameters, lockout schedule, optional wipe and backup password rules stay as they are. Several items refine their implementation, notably the counter persisted before verification and the SQLCipher raw key.
- **Public API:** yes (see What Changes). Confirmed by the user on 2026-12-09.
- **Out of scope:**
  - implementing keys, Keystore, the database, the clipboard, biometrics, backup or screens (the changes that build them implement these specs);
  - R8 configuration itself (change 2);
  - the `RootViewModel` of H30 (first change with screens).
- **Requirements:** RF-01, RF-03 to RF-07, RF-14 to RF-16, RF-23, RF-25 to RF-28, RNF-02, RNF-04, RNF-07, RNF-08, RNF-11 to RNF-13, RNF-16, RNF-18; HU-01, HU-04 to HU-07, HU-15 to HU-17, HU-21 to HU-24.
