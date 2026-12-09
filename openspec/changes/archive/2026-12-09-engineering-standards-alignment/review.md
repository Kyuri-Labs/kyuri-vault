# Review — engineering standards alignment

Date: 2026-12-09 · Reviewer: orchestrator · Status: **approved** (2026-12-09).

The user approved:
- the findings of section 2 and the decisions of section 1;
- the block table of section 4, with two adjustments:
  - **H17:** blind clearing without focus happens only while the SDK's own copy timer for a sensitive clip is still running;
  - **H05:** explicit scenarios that neither a device reboot nor a system time change shortens a wait.
- the reading of H03 (an unverifiable MAC, not a mismatching one), with `resetUnrecoverable` requiring the typed `BORRAR` confirmation and documented as destructive.

Corrections are specified in this change's `proposal.md`, `design.md`, `specs/` and `tasks.md`; the code scope is listed in `design.md` (Goals).

Scope reviewed: `openspec/specs/` (the six capabilities plus `sdk-boundary` and `quality-gates`), the archived change `project-foundation` and its code, `docs/architecture/oss-sdk-api.md` and `docs/architecture/oss-local-database.md`.

Criteria: the "Engineering standards" section of `CLAUDE.md` and the project skills `kotlin-coroutines`, `design-patterns` and `android-security-review`.

No finding changes a closed decision of `CLAUDE.md`. H11 and H13 refine how the MAC-protected counter and the SQLCipher key are implemented, without changing the key hierarchy or the policy.

Severity:
- **High**: a security failure or data loss is possible.
- **Medium**: a likely bug or an ambiguous contract.
- **Low**: consistency or hygiene.

## 1. User decisions (2026-12-09)

| # | Decision | Affects |
|---|---|---|
| D1 | The clipboard is cleared when the vault locks. Secret clips are also flagged sensitive (`ClipDescription.EXTRA_IS_SENSITIVE`) and the timed clearing stays. H17 must be verified, and the background lock case documented (section 3.2). | H17 |
| D2 | Reaching the lockout during a re-authentication locks the open vault. | H04 |
| D3 | Add `VaultState.Initializing` and `VaultState.Unrecoverable`. The spec defines the cases that lead to `Unrecoverable` (corrupted `vault.keys`, invalidated Keystore key, attempts MAC invalid with no recovery) and its exits (restore a backup, or wipe). | H02, H03 |
| D4 | R8 moves to change 2. It brings keep rules for argon2kt and SQLCipher and tests on the release build. | H29 |
| D5 | The skills keep the three rules that anticipated findings: the counter is persisted before the PIN is verified; `vault.keys` is written atomically; the SDK does not close its arguments. | Skills |

## 2. Approved findings and their correction

These go into the change as written here.

### H01 — `VaultState` transitions are not specified · High · approved
- **Where:** `pin-and-unlock/spec.md`, "Successful creation" ("the state is no longer `NotCreated`"); `oss-sdk-api.md` §3.1. No spec has a transition table.
- **Problem:** the specs do not say:
  - which state `create` leads to;
  - what `lock`/`unlock`/`create` do in the wrong state;
  - whether `Locked` re-emits when a wait ends.

  Without this, forbidden transitions cannot be tested.
- **Correction:** add a requirement "Vault state machine" with this table, plus one scenario per allowed transition and one per forbidden transition. Transitions are implemented in a single internal class (`VaultStateMachine`).

  | From | Event | To |
  |---|---|---|
  | `Initializing` | `vault.keys` absent | `NotCreated` |
  | `Initializing` | `vault.keys` valid | `Locked` |
  | `Initializing` | case of D3 | `Unrecoverable` |
  | `NotCreated` | `setup.create` succeeds | `Unlocked` |
  | `Locked` | PIN or biometric unlock | `Unlocked` |
  | `Unlocked` | `lock(reason)` (manual, idle, background, too many attempts — D2) | `Locked` |
  | `Locked` | 10th failure with wipe enabled | `NotCreated` |
  | `Unlocked` | `wiper.wipe` | `NotCreated` |
  | `Unlocked` | 10th failure during re-authentication with wipe enabled (H04) | `NotCreated` |
  | `Locked(lockout)` | wait ends | `Locked(lockout = null)` |
  | `Unrecoverable` | reset (D3 exits) | `NotCreated` |

  Forbidden transitions and their behavior:
  - `lock` in any state other than `Unlocked` is a no-op.
  - `unlock` in `NotCreated`, `Initializing` or `Unrecoverable` returns a typed failure.
  - `unlock` in `Unlocked` returns `Success` without re-deriving keys.
  - `create` outside `NotCreated` returns `AlreadyCreated`.
- **Public API:** no (apart from H02, H03 and H04). **Closed decision:** no.

### H02 — The initial state needs I/O, but `create` is synchronous · Medium · approved (D3)
- **Where:** `KyuriVault.create(context)`. `VaultModule` creates the vault lazily on the main thread.
- **Problem:** knowing whether the state is `NotCreated` or `Locked(lockout…)` requires reading `vault.keys` (disk) and verifying `attempts_mac` (Keystore).
- **Correction:**
  - `VaultState.Initializing` is the initial value.
  - `create` does no I/O; loading runs in `vaultScope` on `io`.
  - The app shows a neutral splash meanwhile.
  - Loading also reads the preferences when H08 is approved.
- **Public API:** **yes** (new sealed subtype). **Closed decision:** no.

### H03 — No state for an unrecoverable vault · Medium · approved (D3)
- **Where:** `oss-local-database.md` §2 ("Factory reset or deletion of the Keystore key → unrecoverable"); `VaultState`.
- **Correction:** add `VaultState.Unrecoverable(reason: UnrecoverableReason)`.
  - **Entry cases.** Each one is evaluated only after the atomic-write recovery of H12 has been tried, that is, after falling back to the `.bak` copy:
    - `KEYS_FILE_CORRUPTED`: `vault.keys` cannot be parsed, or its `format_version` is unsupported.
    - `KEY_INVALIDATED`: `kyuri_vault_pin_v1` is missing or permanently invalidated (`KeyPermanentlyInvalidatedException`, `UnrecoverableKeyException`), so no PIN can ever derive the KEK.
    - `ATTEMPTS_MAC_UNVERIFIABLE`: the attempts MAC cannot be computed because the attempts MAC key is missing or invalidated, and no valid backup copy exists.

    A plain **MAC mismatch** with a working MAC key is **not** `Unrecoverable`: it keeps the existing rule (maximum wait, "Tampered counter" scenario).
  - **Never `Unrecoverable`:** transient Keystore errors (`KeyStoreException` while the service is busy, I/O errors). They keep the vault `Locked` and the operation returns `VaultError.Storage`.
  - **Exits.** Both require typing the confirmation phrase, because no PIN works in this state, and both go through one new SDK operation, `VaultSetup.resetUnrecoverable(confirmation)`. It is valid only in `Unrecoverable`: it deletes the DB, `vault.keys` and the Keystore keys, and moves the state to `NotCreated`.
    - (a) **Restore from backup:** the app runs the creation flow (new PIN) and then the HU-23 import.
    - (b) **Wipe and start empty:** the app runs only the creation flow.
  - Scenarios for each entry case, for each exit, and for the transient errors that must not enter `Unrecoverable`.
- **Public API:** **yes** (`Unrecoverable`, `UnrecoverableReason`, `resetUnrecoverable`). **Closed decision:** no.
- **To confirm:** this reading of D3's "MAC invalid with no recovery" (an unverifiable MAC, not a mismatching one).

### H04 — Re-authentication can reach lockout or wipe without the result saying so · High · approved (D2)
- **Where:** `secrets-and-clipboard` ("PIN re-authentication SHALL count against the same attempt counter"); `ReAuthResult` in `oss-sdk-api.md` §3.4.
- **Correction:**
  - Add `ReAuthResult.VaultWiped` and `ReAuthResult.WrongPin.attemptsBeforeWipe`.
  - Reaching the lockout during a re-authentication locks the vault with the new `LockReason.TOO_MANY_ATTEMPTS`, and the result is `ReAuthResult.LockedOut`.
  - The 10th failure with wipe enabled returns `VaultWiped`, and the state becomes `NotCreated`.
  - One scenario for each case.
- **Public API:** **yes**. **Closed decision:** no.

### H11 — Attempt counter race, and counter written after verification · High · approved · [crypto review]
- **Correction:**
  - One `authMutex` serializes every PIN verification (unlock, re-authentication, PIN change) and every read-modify-write of `vault.keys`.
  - The counter is incremented and persisted (atomically, H12) **before** the PIN is verified, and reset to 0 only after a success.
  - Scenarios:
    - "two concurrent unlocks with a wrong PIN count two attempts";
    - "the process dies during verification and the attempt counts";
    - "no two KDFs run at once from concurrent unlocks".
- **Public API:** no. **Closed decision:** no.

### H12 — `vault.keys` is not written atomically · High · approved
- **Correction:**
  - Atomic write: temporary file, `fsync`, rename (`AtomicFile`, which also keeps a `.bak` until the new file is committed).
  - On read, a damaged file falls back to the valid backup copy.
  - Scenarios: "interrupted write leaves the previous valid content"; "corrupted file with valid backup recovers".
- **Public API:** no. **Closed decision:** no.

### H15 — Lock versus in-flight operations · High · approved
- **Correction:**
  - **Unlock and lock race.** A session epoch counter means an unlock commits `Unlocked` only if no lock was requested after it started. Otherwise it zeroes the VK and returns `UnlockResult.Failure(VaultError.Locked)`.
  - **Key-using operations** (`reveal`, `copySecret`, `export`, `import`, `create` and `update` of entries, `loadForEdit`) run in the session scope, which `lock()` cancels.
  - **Locking is not the same as caller cancellation:**
    - if the **caller's** coroutine is cancelled, `CancellationException` is rethrown;
    - if the **vault** locks during the operation, the result is `Failure(VaultError.Locked)`.

    In both cases every buffer is zeroed and no partial state is persisted.
  - Scenarios for each case.
- **Public API:** no. **Closed decision:** no.

### H20 — Several `KyuriVault` instances are possible · High · approved
- **Correction:** `KyuriVault.create` guarantees one instance per process:
  - the first call creates it;
  - later calls with an equal configuration return the same instance;
  - a call with a different configuration throws `IllegalStateException` (a programming error, as with `SecurityPolicy`).

  The instance is held by an internal process-level holder. The app still receives it through Hilt, so this is not a service locator (`design-patterns`). SDK tests reset the holder through an internal test hook.

  Scenarios: "second create returns the same instance"; "create with another configuration is rejected".
- **Public API:** no (behavior and KDoc). **Closed decision:** no.

### H21 — No requirement covers cancellation · High · approved
- **Correction:**
  - A general requirement in the new capability `sdk-concurrency`:
    - `CancellationException` is rethrown, never mapped to `VaultResult`;
    - buffers are zeroed in `finally`;
    - no partial persistent state is left.
  - Scenarios per operation:

    | Operation | On cancellation |
    |---|---|
    | `setup.create` | Rollback: delete the Keystore keys and the file. `vault.keys` is written last. |
    | `export` | The temporary file is deleted. |
    | `import` | The transaction rolls back. |
    | `changePin` | Atomic: the new PIN or the old one, never neither. |
    | `wipe` and `resetUnrecoverable` | Not cancellable once started (`NonCancellable`). `vault.keys` is deleted first and the state always ends in `NotCreated`. |
    | `unlockWithPin` | An attempt already counted stays counted. |
- **Public API:** no. **Closed decision:** no.

### H26 — Public `VaultConfig.clock` allows bypassing the lockout · High · approved
- **Correction:**
  - `VaultClock` and the `clock` parameter become `internal`; nothing about time is public.
  - SDK unit and instrumented tests (same module, so they can see `internal`) build the vault through an internal factory with a test clock.
  - `VaultConfig` keeps only `policy` and `databaseName`.
  - A contract test asserts that no public signature mentions a clock.
- **Public API:** **yes** (removed from the target catalog; not implemented yet, so the `.api` dump does not change today). **Closed decision:** no.

### H29 — R8 and consumer rules arrive late · Low · approved (D4)
- **Correction (applies to change 2, recorded here):**
  - Release builds enable `isMinifyEnabled` and `isShrinkResources` in `:app`.
  - `:vault-sdk` ships `consumer-rules.pro` with the keep rules argon2kt and SQLCipher need (JNI entry points), nothing broader.
  - The app's release build strips `android.util.Log` with `-assumenosideeffects`.
  - Tests on the release build: CI runs `assembleRelease`, plus a smoke instrumented test on a minified variant. That test creates a vault, unlocks it and reads an entry, so missing JNI keep rules fail CI.
  - `oss-tech-stack.md` §10 moves "R8 stripping" from change 5 to change 2. The official skill `r8-analyzer` is installed then.
- **Public API:** no. **Closed decision:** no.

## 3. Verifications (H13, H17, H28)

### 3.1 H13 — SQLCipher key handling · verified

Evidence:
- **sqlcipher-android source** (`sqlcipher/sqlcipher-android`, main, 2026-12-09):
  - `SupportOpenHelperFactory(byte[] password)` keeps the array reference and passes it to `SQLiteOpenHelper` → `SQLiteDatabaseConfiguration.password`. Nothing clears it.
  - `SQLiteConnection` keys **every connection it opens** with `nativeKey(connectionPtr, mConfiguration.password)`, which calls `sqlite3_key(db, bytes, length)` with the raw bytes.
- **Zetetic SQLCipher API page:**
  - "The default configuration uses 256,000 PBKDF2 iterations"; the default KDF is `PBKDF2_HMAC_SHA512`.
  - Raw key data "Without Key Derivation" is given as `PRAGMA key = "x'<64 hex>'"`, "a 64 character hex string, which will be converted directly to 32 bytes".
  - `sqlite3_key()` "is actually called internally by the PRAGMA interface".
  - The page does **not** say explicitly that passing the bytes of `x'…'` to `sqlite3_key()` is treated as raw.

Conclusions:
1. Passing the HKDF DB key as plain bytes makes SQLCipher run PBKDF2-HMAC-SHA512 with 256,000 iterations **for every connection it opens** (several with WAL). That is on top of Argon2id. The key already has 256 bits, so this adds no security and puts the 1.5 s unlock budget (RNF-18) at risk.
2. The key array must stay alive while the database is open, because new connections re-key with it. It cannot be zeroed right after opening.

Proposed correction:
- The SDK passes the ASCII bytes of `x'<64 lowercase hex>'`, built directly in a `ByteArray` without any `String`.
- It keeps that array for the session and zeroes it **after** the database is closed on lock.
- The salt stays in the file header (default; no plaintext header needed).
- Instrumented tests:
  - a database created with the raw-key bytes opens with `PRAGMA key = "x'…'"` on a separate connection (proves raw interpretation);
  - it does not open with the same 32 bytes passed as a passphrase;
  - an open-time measurement is recorded against RNF-18.
- `oss-local-database.md` §2 and §10 are updated.
- `[crypto review]`. **Public API:** no. **Closed decision:** no.

### 3.2 H17 — Clipboard · verified

Evidence (Android developer documentation):
- **Android 10 privacy changes, "Limited access to clipboard data":** "Unless your app is the default input method editor (IME) or is the app that currently has focus, your app cannot access clipboard data on Android 10 or higher."
- **`ClipboardManager` reference:**
  - without focus, `getPrimaryClip()` and `getPrimaryClipDescription()` return `null`, and `hasPrimaryClip()` returns `false`;
  - `setPrimaryClip()` and `clearPrimaryClip()` document **no** focus condition. The documentation neither allows nor forbids writing from the background explicitly.
- **Copy-paste guide, "Add sensitive content to the clipboard":**
  - the flag is set on the `ClipDescription` extras before `setPrimaryClip()`: `ClipDescription.EXTRA_IS_SENSITIVE` when compiled against API 33+, `"android.content.extra.IS_SENSITIVE"` otherwise;
  - it "prevents sensitive content from appearing in the visual confirmation of copied content in Android 13 and higher";
  - the `ClipDescription` reference adds that the extra "does not change clipboard behavior or add additional security".
- **Not documented in the pages read:** automatic clearing of the clipboard by the system, and the API level of `ClipDescription.getTimestamp()`. The review's earlier mention of an Android 13+ auto-clear is withdrawn, and neither is relied on.

Consequence: minSdk is 30, so on every supported version the SDK can check that the clip is still its own **only while the app has window focus**.

Proposed correction, together with D1:
1. **One active ticket.** A new copy cancels the previous timer and replaces the ticket. The timer lives in `vaultScope` (the process), not in the session, so locking does not cancel it.
2. **Marking.**
   - Every clip carries an SDK label and an extra with a random nonce kept in memory.
   - Secret clips (`copySecret`, `copyGenerated`) also carry the sensitive flag (API-dependent key above).
   - The flag is presentation only; clearing is what protects the secret.
3. **Clearing with focus** (timer expiry or lock while the app has window focus): read the description and clear only if the nonce matches ("Clipboard replaced" scenario kept).
4. **Clearing without focus** (the idle timer or timer expiry fires while the app is in the background), for a **sensitive** clip: call `clearPrimaryClip()` without comparing, because comparing is impossible. Trade-off: this can erase something the user copied later in another app. A non-sensitive clip (`copyPlain`) is not cleared blindly; it is checked when focus returns. **Pending your approval.**
5. **Lock in the background** (D1, documentation requested). Two paths:
   - (a) The process is alive and the idle timer fires in the background: the lock runs immediately and the sensitive clip is cleared blindly (point 4).
   - (b) The process is cached or frozen, so `delay` does not run: the background timeout is detected when the app comes back (`ON_START`). The lock happens then, and the clipboard check runs on the next window-focus gain, where the comparison is possible (point 3). Until the app returns, the secret stays in the clipboard. This residual risk is documented in `secrets-and-clipboard` and in the threat model.
6. **Process death with an active ticket.**
   - The nonce and the deadline are persisted in a `noBackupFilesDir` file. They are not secrets: the nonce does not reveal the content.
   - On the next launch, once the window has focus, a clip carrying that nonce is cleared.
   - If the app is never reopened, the clip stays until it is overwritten. This is documented as a residual risk.
7. **Instrumented tests on API 30 and 36** (the design changes if they fail):
   - `clearPrimaryClip()` from a backgrounded app removes the clip;
   - description extras round-trip and are readable with focus;
   - lock with focus clears only the SDK's own clip;
   - the sensitive flag is present on secret clips.

**Public API:** no. **Closed decision:** no.

### 3.3 H28 — Enforcing the standards with detekt · verified

Evidence:
- `default-detekt-config.yml` inside `detekt-core-2.0.0-alpha.7.jar` lists these rules:

  | Rule set | Rule | Default |
  |---|---|---|
  | `coroutines` | `GlobalCoroutineUsage` | inactive |
  | `coroutines` | `InjectDispatcher` (IO, Default, Unconfined) | **active** |
  | `coroutines` | `SuspendFunSwallowedCancellation` | inactive |
  | `coroutines` | `RedundantSuspendModifier`, `SleepInsteadOfDelay`, `SuspendFunWithFlowReturnType` | active |
  | `style` | `ForbiddenMethodCall` | inactive |
  | `style` | `ForbiddenImport` | inactive by default; active in our config |
  | `exceptions` | `PrintStackTrace`, `TooGenericExceptionCaught`, `SwallowedException` | active |

- The rule classes `InjectDispatcher`, `ForbiddenMethodCall` and `SuspendFunSwallowedCancellation` reference `dev.detekt.api.RequiresAnalysisApi`: they need type resolution. `GlobalCoroutineUsage` and `ForbiddenImport` do not.
- The plugin exposes type-resolution tasks (`detektMain`, `detektTest`, `detektDebug`, …). CI (`lint` job) and `verifyLocal` run only the plain `detekt` task.
- `./gradlew detektMain detektTest` passes on the current tree (run on 2026-12-09, BUILD SUCCESSFUL in 27 s).

Conclusion: `InjectDispatcher` is active by default but is **not enforced today**, because no build runs a type-resolution task. The other type-resolution rules would also be silently ignored.

Proposed correction:
- CI `lint` and `verifyLocal` run `detektMain detektTest`. During implementation, a temporary violation checks whether these tasks also report the non-type rules. If they do, they replace `detekt`; if not, both run.
- Activate:
  - `GlobalCoroutineUsage` and `SuspendFunSwallowedCancellation`, in the shared config;
  - `ForbiddenMethodCall` in the **SDK** config, for `android.util.Log.*`, `kotlin.io.print`, `kotlin.io.println` and `kotlinx.coroutines.runBlocking`. `runBlocking` is also forbidden in app `main` sources.
- `PrintStackTrace` and `TooGenericExceptionCaught` are already active.
- `quality-gates` gains a requirement with a scenario: "a `Dispatchers.IO` literal in SDK main code fails the lint job".
- **Public API:** no. **Closed decision:** no.

## 4. Remaining findings — block approval

One line per finding: the correction proposed. "API" means the public API changes. No row changes a closed decision. Full rationale for each is kept in section 5.

### High
None remain: every high-severity finding is approved (section 2).

### Medium

| # | Finding | Proposed correction | API |
|---|---|---|---|
| H05 | Two sources of truth for the lockout, and wall-clock times | Derive the countdown from `state`. Persist `lockout_remaining_ms` under the MAC, anchored to the monotonic clock. All SDK timers are monotonic; public `Instant`s are informational. | Possible |
| H06 | Synchronous biometric requests do Keystore work | `biometricUnlockRequest`, `ReAuthenticator.biometricRequest` and `biometricEnrollRequest` become `suspend` on `io`. | Yes |
| H08 | Storage of `SecurityPreferences` is undefined | Store `auto_lock` and `clipboard_timeout` in `vault.keys` under the MAC and load them during `Initializing`. `biometricEnabled` is derived. | No |
| H09 | `observeSummaries` on lock is undefined | On lock, the flow emits an empty list and stops touching the DB (`flatMapLatest` on `state`). Same for `isClosed` and `active`. | No |
| H10 | Main-safety and dispatchers have no requirement | New capability `sdk-concurrency`: main-safe public `suspend` functions, internal `VaultDispatchers`, a dispatcher table, and `lock()` semantics. | No |
| H13 | SQLCipher key: redundant PBKDF2 and lifetime (verified, §3.1) | Raw key `x'<hex>'` built in a `ByteArray`, kept for the session and zeroed after the DB closes. Instrumented proof and timing. | No |
| H14 | Concurrent KDFs (64 + 256 MiB) without a limit or a typed error | One-permit semaphore for every KDF, and `VaultError.InsufficientMemory`. Parameters are never lowered. | Yes |
| H16 | `AuthToken` consumption is not atomic | Atomic consume (compare-and-set). Scenario: concurrent use → exactly one succeeds. Tokens are invalidated on lock. | No |
| H17 | Clipboard design (verified, §3.2) | One ticket; process-scoped timer; nonce marker; sensitive flag; compare with focus; **blind clear of sensitive clips without focus**; persisted marker for process death; tests on API 30 and 36. | No |
| H18 | `SecretValue` close races with a concurrent read | `close()` and `useChars` are mutually exclusive. Use after close throws `IllegalStateException`; a double close is a no-op. | No |
| H19 | The idle timer ignores IME typing and frozen processes | Text fields also report interaction. `onUserInteraction` stores an atomic monotonic timestamp. One idle job per session; elapsed time is checked on `ON_START`. | No |
| H22 | Compose secret fields hold `String`/`CharSequence` | Document an accepted limitation with mitigations: `SecureTextField` + `TextFieldState`, copy into a `CharArray`, `clearText()` after handoff and on lock, nothing saveable. | No |
| H23 | Ownership of `AutoCloseable` arguments is undefined | The SDK borrows arguments; the caller closes them. Only `SecretValue.wrap` consumes its input. KDoc and tests. | No (contract) |
| H24 | `EntryDraft` is a `data class` holding secrets | Plain classes with a safe `toString()`; no `copy` aliasing buffers. | Yes |
| H27 | Public `PinnedHttpClientFactory` exposes OkHttp to the app | Make it `internal` and test it with MockWebServer in the SDK. The `security-settings` wording becomes "internal library capability". | Yes |
| H28 | Standards not enforced by tooling (verified, §3.3) | Run `detektMain detektTest` in CI and `verifyLocal`; enable `GlobalCoroutineUsage`, `SuspendFunSwallowedCancellation`, and `ForbiddenMethodCall` in the SDK. | No |

### Low

| # | Finding | Proposed correction | API |
|---|---|---|---|
| H07 | `generatePassphrase` loads the EFF list synchronously | `suspend fun generatePassphrase`. `generate` and `strength` stay synchronous, documented as O(n), n ≤ 1,024, no I/O. | Yes |
| H25 | `SecretValue.useChars` is public and `inline` | Remove `inline`. KDoc: do not retain the array. | Yes (ABI) |
| H30 | `MainActivity` passes the SDK into a composable | In the first UI change, a `RootViewModel` exposes the navigation state and the composable receives state only. | No |
| H31 | Minor doc inconsistencies | `oss-sdk-api.md` §6 → `checkKotlinAbi`; package `network`/`net` (disappears with H27); note on `ByteArray` `equals` in the Room entities. | No |

## 5. Rationale of the remaining findings

- **H05.** `Locked.lockout.until` and `VaultSession.lockoutCountdown` can disagree about the same wait. `vault.keys` stores only a wall-clock `lockout_until`. That cannot satisfy "survive restarts and clock rollbacks", because `elapsedRealtime` resets at boot and the system time can change.
- **H06.** Building a `CryptoObject` needs `Cipher.init` with a Keystore key, which is IPC with the TEE or StrongBox. `biometricEnrollRequest` also generates the key, which can take hundreds of milliseconds in StrongBox. On the main thread this causes jank or an ANR. `init` is also where `KeyPermanentlyInvalidatedException` appears.
- **H07.** The first call reads 7,776 words from assets.
- **H08.** `autoLock` and `clipboardTimeout` have no defined storage, while a `StateFlow` needs a loaded initial value and `autoLock` is needed at unlock time. Keeping them under the MAC prevents relaxing them by editing the file.
- **H09.** Locking closes the database. A Room flow that is still collected either throws on the closed database or keeps the last list in memory.
- **H10.** `oss-sdk-api.md` §1 says only that "`suspend` functions switch threads on their own". It does not say which work runs where, the dispatchers are not injectable (so virtual-time tests are impossible), and no requirement tests main-safety.
- **H13.** See §3.1.
- **H14.** Nothing prevents a backup `inspect` during an unlock, or two exports at once. A failed native allocation is not a `VaultError`.
- **H16.** Two concurrent operations with the same token can both pass the "unused" check.
- **H17.** See §3.2. Two copies would also create two timers, and the first could clear the second clip.
- **H18.** The auto-close timer of a `RevealedSecret` can zero the buffer while the UI reads it inside `useChars`.
- **H19.** IME text does not go through `Activity.onUserInteraction()`, so the vault would lock while the user types a long note. Cached processes are frozen, so `delay` does not run in the background.
- **H22.** Text typed into a Compose field lives in a buffer the app cannot zero. The rule "never `String`" cannot hold there, and the spec does not say so. The PIN is not affected: it uses the app's own keypad.
- **H23.** For `unlockWithPin`, `changePin`, `export`, `inspect`, `copyGenerated` and `create(draft)`, nothing says who closes the arguments. The result is either a double close or a leak.
- **H24.** `copy()` shares the same `SecretValue` between two drafts, so closing one closes the other. Generated `equals` and `hashCode` make no sense for `AutoCloseable` values.
- **H25.** A public `inline` function can only reach `@PublishedApi internal` members, which then become part of the ABI. It also invites returning the live array (`useChars { it }`).
- **H27.** `OkHttpClient` in a public signature forces `api(okhttp)`, which puts OkHttp on the app's compile classpath; `checkForbiddenDependencies` only checks declared dependencies. Only SDK tests use it.
- **H30.** Acceptable for a placeholder, but it would set a precedent against UDF and state hoisting.
- **H31.** Housekeeping only.

## 6. Reviewed and unchanged

- `lock()` and `onUserInteraction()` stay synchronous; see H10 and H19 for what they do.
- `validatePin`, `validate`, `validateExportPassword` and `newLayout` stay synchronous: they are pure, trivial CPU work.
- `SecurityStatusProvider.current()` and `getDetail` stay one-shot `suspend` calls. A `Flow` would be speculative.
- These patterns are applied correctly: Facade, typed results, Repository, Strategy (`KdfParams`, `SecurityPolicy`), value objects, and single-use `AuthToken`.
- No `Locked.reason` is added beyond what D2 needs (no spec asks for it).

## 7. Planned shape of the change

- **New capability `sdk-concurrency`:** H10, H11, H14, H15, H20, H21.
- **Deltas:**
  - `pin-and-unlock`: H01–H06, H11, H19;
  - `secrets-and-clipboard`: H16–H18, H22, H23;
  - `entries`: H09, H24;
  - `security-settings`: H08, H26, H27;
  - `backup-and-wipe`: H14, H21, the `Unrecoverable` exits;
  - `sdk-boundary`: H25–H27;
  - `quality-gates`: H28, H29.
- **Docs:**
  - `oss-sdk-api.md`: catalog, §1, §4, §6, implementation status;
  - `oss-local-database.md`: §2.1 new fields and atomic write, §2 SQLCipher key, §10;
  - `oss-tech-stack.md` §10: R8 moves to change 2;
  - `traceability.md`.
- **Code in this change:** only the build-level items (detekt rules and tasks, H28) and the walking-skeleton adjustments that are already public:
  - `VaultState.Initializing`;
  - the single-instance `create`.

  These update `vault-sdk.api`. Everything else is specified here and implemented by the change that builds each component.
