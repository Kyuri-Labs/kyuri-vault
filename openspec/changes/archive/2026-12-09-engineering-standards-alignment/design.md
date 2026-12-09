# Design

## Context

See `proposal.md` (Why) and `review.md` (findings, evidence and user decisions D1–D5).

Today the SDK is a walking skeleton:
- `KyuriVault.create(context)` returns a new `DefaultKyuriVault` on every call;
- `VaultState` has only `NotCreated`;
- there is no coroutine scope or dispatcher yet.

CI and `verifyLocal` run the plain `detekt` task, which skips every rule that needs type resolution. Most of the components this change specifies (keys, `vault.keys`, database, clipboard, biometrics, backup) are built by later changes. This design fixes **how** they must be built, so those changes start aligned. The code part of this change is limited to the items listed under Goals.

## Goals / Non-Goals

**Goals:**
- Code now:
  - detekt rules and type-resolution tasks in CI and `verifyLocal`;
  - `VaultState.Initializing` with an asynchronous initial load;
  - single-instance `KyuriVault.create`;
  - the internal concurrency foundation (`VaultDispatchers`, `VaultClock`, `vaultScope`, `VaultStateMachine`) that these items need;
  - the regenerated `vault-sdk.api`.
- Binding implementation decisions for the later changes: D6 to D11 below.
- Documentation aligned in the same change: `oss-sdk-api.md` (done ahead, at the user's request), `oss-local-database.md`, `oss-tech-stack.md`, `traceability.md`, and the two skills that mention the clipboard rule.

**Non-Goals:**
- Implementing keys, Keystore, `vault.keys`, the database, the clipboard, biometrics, backup or any screen.
- R8 configuration (change 2, decision D4 of the review).
- `RootViewModel` (H30, first change with screens).
- `VaultConfig` and its "different configuration is rejected" rule (D2: lands with `VaultConfig` in change 2).

## Decisions

### D1. Internal execution context and time source
- `internal interface VaultDispatchers { val default; val io }`, with a `Platform` implementation. That file is the only place allowed to name `Dispatchers.Default`/`IO`; it carries a file-level `@Suppress("InjectDispatcher")` with a comment.
- `internal interface VaultClock { fun elapsedRealtime(): Duration; fun now(): Instant }`. `System` uses `SystemClock.elapsedRealtime()`. Every expiry uses `elapsedRealtime`; `now` only feeds informational `Instant`s.
- `DefaultKyuriVault` owns `vaultScope = CoroutineScope(SupervisorJob() + dispatchers.default)`, which lives as long as the process. A session scope (child of `vaultScope`) is created on unlock and cancelled on lock (change 3).
- *Alternative:* expose dispatchers and clock in `VaultConfig` for testability. Rejected: it lets the app relax the policy (H26, `sdk-boundary` "No replaceable security dependencies"). Tests reach the internal constructor from the same module.

### D2. One instance per process
- `internal object VaultInstanceHolder` keeps the instance behind a `synchronized` check-and-create.
- `KyuriVault.create` stores only `context.applicationContext` and returns the held instance on later calls.
- An internal `resetForTest()` lets SDK tests start clean; it lives in `internal`, so the app cannot call it.
- When `VaultConfig` arrives (change 2), `create(context, config)` throws `IllegalStateException` if `config` differs from the held one, and returns the held instance otherwise.
- This is not the "singleton with mutable global state" anti-pattern of `design-patterns`: the holder guarantees uniqueness, which H11 and H15 need. The state lives in `DefaultKyuriVault`, and the app receives the instance through Hilt, not by asking a locator.
- *Alternative:* a file lock to detect a second instance. Rejected: the second instance would still exist and only fail later.

### D3. Initialization and the state machine
- `internal class VaultStateMachine` owns the private `MutableStateFlow<VaultState>`. It exposes the read-only `state` and one function per transition of the spec table; a call that is invalid in the current state is a no-op that returns `false`. Only this class writes the state.
- `DefaultKyuriVault` starts in `Initializing` and launches `initialize()` in `vaultScope` on `dispatchers.io`.
- In this change, `initialize()` only checks that no vault files exist and moves to `NotCreated`, because `vault.keys` has no implementation yet. Change 3 extends it to `Locked` and `Unrecoverable`, and to the leftover clean-up after an interrupted wipe.
- The app shows a neutral, empty placeholder while `Initializing`, with no new strings: the placeholder `when` gains the branch.

### D4. Serialized PIN verification (change 3)
- One `authMutex` (`kotlinx.coroutines.sync.Mutex`) wraps every PIN verification and every read-modify-write of `vault.keys`.
- Order inside the lock:
  1. read;
  2. check the wait;
  3. **persist the incremented counter**;
  4. derive and verify;
  5. persist the reset on success.
- Biometric unlock also takes the mutex for the counter reset.
- See `kotlin-coroutines` §4.

### D5. Durable `vault.keys` (change 3)
- Writes go through the platform `android.util.AtomicFile` (write a new file, `fsync`, rename). No new dependency.
- Before each write, the current committed file is copied to `vault.keys.prev`, also atomically. A read that cannot parse the current file (or finds an unsupported `format_version`) tries `vault.keys.prev` before declaring `Unrecoverable(KEYS_FILE_CORRUPTED)`. A file that parses but whose attempts MAC does not match, with a working MAC key, does **not** fall back: it applies the maximum wait (`pin-and-unlock` "MAC mismatch"), so corrupting the file cannot reset the counter.
- *Alternative:* rely on AtomicFile's own legacy backup. Rejected: since API 30 it no longer keeps a backup after a successful commit, so a file corrupted later (not during a write) would have no fallback.

### D6. Lockout timing (change 3)
- `vault.keys` replaces `lockout_until` (epoch ms) with `lockout_remaining_ms`, covered by the attempts MAC.
- While the process lives, the SDK anchors the wait to `elapsedRealtime` and writes a checkpoint of the remaining time:
  - when the wait starts;
  - every 30 s;
  - on `ON_STOP`.
- On load, the wait resumes from the checkpoint, which is never smaller than the real remaining time.
- Wall-clock changes are ignored. A reboot can extend a wait by at most one checkpoint interval; that is accepted.
- Public types expose durations, not `Instant`s:
  - `UnlockResult.LockedOut(remaining)`;
  - `ReAuthResult.LockedOut(remaining)`;
  - `Lockout.waiting`;
  - `VaultSession.lockoutCountdown`, derived from the same internal source, so there is one source of truth.
- *Alternative:* boot count (`Settings.Global.BOOT_COUNT`) plus wall clock. Rejected: boot count only detects a reboot; it does not say how long the device was off. The checkpoint is simpler and never shortens.

### D7. Lock versus in-flight work (change 3 onward)
- A session epoch (`AtomicLong`) is read when an unlock starts. `lock()` increments it. An unlock commits `Unlocked` only if the epoch did not change; otherwise it zeroes the VK and returns `Failure(Locked)`.
- Key-using operations run as children of the session scope (`withContext(sessionScope.coroutineContext + dispatcher)`), so `lock()` cancels them.
- To keep vault-lock and caller-cancellation apart, an operation checks `sessionJob.isCancelled && callerJob.isActive`:
  - true → return `Failure(Locked)`;
  - otherwise rethrow the `CancellationException`.
- Buffers are zeroed in `finally`; suspending clean-up uses `NonCancellable`.
- `lock()` stays synchronous: it increments the epoch, zeroes in-memory keys, cancels the session scope and asks the state machine for `Locked`. It then closes the database on `io` in `vaultScope`, and zeroes the database key bytes after the close (D11).

### D8. One key derivation at a time (change 2 onward)
- A process-wide `Semaphore(1)` wraps every Argon2id call.
- The argon2kt allocation of its direct buffer is caught for `OutOfMemoryError` **only around that allocation** and mapped to `VaultError.InsufficientMemory`. KDF parameters are never lowered.

### D9. Clipboard (change 4)
- **Marking:**
  - each clip gets the label `kyuri-vault`;
  - an extra `com.kyuri.vault.CLIP_ID` holds a random 128-bit nonce in hexadecimal;
  - sensitive clips also get `ClipDescription.EXTRA_IS_SENSITIVE` on API 33+ or `"android.content.extra.IS_SENSITIVE"` below (compiled against 37, so the constant is used behind `Build.VERSION` checks).
- **One active ticket** in `SecureClipboard`, whose timer runs in `vaultScope`. A new copy cancels the previous timer.
- **Clearing algorithm**, used by the timer, `lock()` and focus re-checks:
  1. Read `getPrimaryClipDescription()`.
  2. If it is non-null, the app has focus: clear only when the nonce matches.
  3. If it is null, either the app has no focus or the clipboard is empty: clear blindly **only** if the ticket is sensitive and its timer is still running. Otherwise leave the ticket pending.

  No explicit focus detection is needed: a null description is handled the same in both cases, and blind-clearing an empty clipboard is harmless.
- **Re-check points for pending tickets:** process `ON_RESUME`, and the next `onUserInteraction()`, which only happens with focus.
- **Process death:** the pending nonce and the sensitivity flag are stored in `noBackupFilesDir/clipboard.pending`. That file holds no secret. It is read at initialization and re-checked at the first re-check point.
- **Instrumented tests** on API 30 and 36 confirm that background `clearPrimaryClip()` and the extras round-trip work. If a test contradicts this design, the clipboard change stops and returns to the orchestrator.

### D10. Secret values (change 2 onward)
- `SecretValue` guards its buffer with a `ReentrantReadWriteLock`: `useChars` takes the read lock and `close()` takes the write lock, so a close waits for readers to finish. A `closed` flag makes `close` idempotent, and `useChars` on a closed value throws `IllegalStateException`.
- `useChars` is not `inline`.
- `EntryDraft` subtypes are regular classes with a safe `toString()`; `close()` closes their `SecretValue`s.

### D11. SQLCipher key (database change)
- Follows `review.md` §3.1: the key is passed as the ASCII bytes of `x'<64 hex>'`, built in a `ByteArray` without a `String`, held for the session and zeroed after the database is closed.
- Instrumented tests:
  - the key is interpreted as raw (a separate connection keyed with `PRAGMA key = "x'…'"` opens the database);
  - the same 32 bytes passed as a passphrase do not open it;
  - the open time is recorded against RNF-18.

### D12. detekt with type resolution (this change)
- `config/detekt/detekt.yml` (both modules):
  - `coroutines>GlobalCoroutineUsage` active;
  - `coroutines>SuspendFunSwallowedCancellation` active;
  - `InjectDispatcher` stays active (default);
  - `style>ForbiddenMethodCall` active with `kotlinx.coroutines.runBlocking` (production sources only; tests excluded through the rule's `excludes`), keeping detekt's default entries.
- `config/detekt/detekt-sdk.yml` adds `android.util.Log.*`, `kotlin.io.print` and `kotlin.io.println` to `ForbiddenMethodCall` for the SDK. The full list is repeated, because a layered config replaces the list.
- CI `lint` job and root `verifyLocal` run `detektMain detektTest`. The implementer checks with temporary violations whether these tasks also report rules that need no type resolution, such as `ForbiddenImport`:
  - if they do, they replace `detekt`;
  - otherwise `detekt` stays alongside them.
  The result is recorded in `oss-tech-stack.md` §5.
- *Outcome (task 2.3):* `detektMain` also reports rules without type resolution, so plain `detekt` was removed from CI and `verifyLocal`. `ForbiddenMethodCall` does not accept wildcards in detekt 2.0.0-alpha.7, so `android.util.Log.*` is written as the explicit list `v`, `d`, `i`, `w`, `e`, `wtf`, `println`.

### D13. API catalog and dump
- `oss-sdk-api.md` already reflects the full target API of this change (requested by the user ahead of implementation). Its "Implementation status" table marks what exists in code.
- The dump changes only for `VaultState.Initializing`. Every other API change applies to declarations that do not exist yet and is picked up by `updateKotlinAbi` in the change that implements them.

## Risks / Trade-offs

- [Blind clear without focus erases a clip another app wrote within the copy window] → Limited to sensitive clips while their timer runs (user decision). Documented in the spec and the threat model notes.
- [A secret stays in the clipboard if the process is frozen or killed and the app is not reopened] → Documented residual risk. The persisted marker clears it on next launch. The sensitive flag hides it from the copy preview.
- [Background `clearPrimaryClip()` is not documented as allowed] → Instrumented tests on API 30 and 36 gate the clipboard change (D9).
- [Raw-key equivalence through `sqlite3_key` is not explicitly documented] → The instrumented proof in D11 is mandatory before the database change is archived.
- [detekt 2 alpha rule behavior differs from 1.x docs] → Rules verified against the alpha.7 default config. Temporary violations prove each rule fires (task 2.4).
- [Lockout checkpoints add writes to `vault.keys`] → At most 120 writes for a 1 h wait, each atomic. Acceptable.
- [A reboot can extend a wait by up to 30 s] → It never shortens it, which is what the spec requires.
- [Single-instance holder complicates tests] → Internal `resetForTest()`, used in `@BeforeEach`/`@After`.

## Migration Plan

There are no users or data. The change is code, configuration and documentation on a branch; rollback is reverting the branch. Later changes implement the remaining specs; `openspec verify` for each of them checks the scenarios added here.
