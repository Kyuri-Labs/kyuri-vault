# Tasks

Only task 1.2 carries the `[crypto review]` tag. It touches key and `vault.keys` design in documentation. No code task touches keys, Keystore, PIN, KDF, encryption or attempts.

Skills per task are named in brackets; the implementer loads them before starting (`.claude/agents/implementer.md`).

## 1. Documentation and skills

- [x] 1.1 (orchestrator) Update `docs/architecture/oss-sdk-api.md` with every approved API change (H06, H07, H14, H24, H25, H27, the new states, `resetUnrecoverable`, durations instead of `Instant`s, `VaultError.InvalidState`), the boundary rules (threading, cancellation, ownership, time), internal components with the dispatcher table, the app's navigation per state, and contract tests. Mark the "Implementation status" rows (In code / Planned / Removed). Verified: every declaration named in the specs of this change exists in the catalog with the same name.
- [ ] 1.2 (implementer) [crypto review] [`android-security-review`] Update `docs/architecture/oss-local-database.md`:
  - §2.1 `vault.keys`: replace `lockout_until` with `lockout_remaining_ms`; add `auto_lock` and `clipboard_timeout`; extend `attempts_mac` to cover them; describe the atomic write and the `vault.keys.prev` recovery copy (design D5, D6).
  - §2: SQLCipher raw key `x'<hex>'` and its lifetime (design D11).
  - §10: `vault.keys.prev` and `clipboard.pending`.
  - §11: tests for atomic write and recovery, raw-key proof, and lockout across reboot and time change.

  Verify that every field and test named in the `pin-and-unlock`, `security-settings` and `secrets-and-clipboard` deltas appears in the document.
- [ ] 1.3 (implementer) Update `docs/architecture/oss-tech-stack.md`:
  - §10: R8 with argon2kt and SQLCipher keep rules and release-build tests moves from change 5 to change 2.
  - §1: remove `net` from the public subpackages (SSL pinning is internal).
  - §5: detekt runs with type resolution (`detektMain`, `detektTest`) and the rules of design D12.

  Verify that no other document still places R8 in change 5 (`grep -rn "R8" docs`).
- [ ] 1.4 (implementer) Update `docs/product/traceability.md` with the new capability `sdk-concurrency` and the requirements added in this change, mapped to their RF, RNF and HU; verify every requirement header in this change's specs appears in the document.
- [ ] 1.5 (orchestrator) Align the skills with the approved clipboard rule (blind clear without focus only for a sensitive clip whose timer is still running), the states `Initializing`/`Unrecoverable` and `resetUnrecoverable`:
  - `android-security-review` (MASVS-STORAGE clipboard item);
  - `kotlin-coroutines` (§8 test list);
  - `compose-screen` (navigation per state).

  Verify with a grep that no skill still says the SDK only clears its own clip in every case.
- [ ] 1.6 (orchestrator) Review the documentation diff against the specs and `review.md`; done when no document contradicts a scenario of this change.

## 2. Static analysis with type resolution

- [ ] 2.1 (implementer) [`kotlin-coroutines`] Configure detekt (design D12):
  - in `config/detekt/detekt.yml`, activate `GlobalCoroutineUsage`, `SuspendFunSwallowedCancellation`, and `ForbiddenMethodCall` with `kotlinx.coroutines.runBlocking` for production sources (tests excluded), keeping detekt's default forbidden methods;
  - in `config/detekt/detekt-sdk.yml`, add `android.util.Log.*`, `kotlin.io.print` and `kotlin.io.println` to the SDK's `ForbiddenMethodCall` list.

  Verify that `./gradlew detektMain detektTest` passes on the current code.
- [ ] 2.2 (implementer) Run detekt with type resolution in CI and locally: the `lint` job of `.github/workflows/ci.yml` and the root `verifyLocal` task run `detektMain detektTest`. Update `README.md`/`CONTRIBUTING.md` if they name the detekt task. Verify that the workflow YAML parses (and passes `actionlint` if available) and that `./gradlew verifyLocal --dry-run` lists `detektMain` and `detektTest` for both modules.
- [ ] 2.3 (implementer) Prove each rule fires: add temporary violations, one at a time, and record the detekt output in the task report, then revert all of them. Done when every violation fails `detektMain` and the tree is back to green.
  - In SDK `main`: `Dispatchers.IO` outside the provider; `android.util.Log.d`; `println`; `GlobalScope.launch`; `runBlocking`; `runCatching` around a suspending call in a `suspend` function.
  - In app `main`: `runBlocking`.
  - `ForbiddenImport` of `com.kyuri.vault.internal` in the app, to learn whether `detektMain` also reports rules without type resolution. If it does, the plain `detekt` task is removed from CI and `verifyLocal`; otherwise it stays. Record the outcome in `oss-tech-stack.md` §5.
- [ ] 2.4 Verification: `./gradlew verifyLocal`

## 3. SDK: concurrency foundation, `Initializing` and single instance

- [ ] 3.1 (implementer) [`kotlin-coroutines`, `design-patterns`] Add internal `VaultDispatchers` (with `Platform`, the only file allowed to name `Dispatchers.Default`/`IO`, with a file-level `@Suppress("InjectDispatcher")` and a comment) and internal `VaultClock` (monotonic `elapsedRealtime`, informational `now`) under `com.kyuri.vault.internal.concurrency`. Verify with `./gradlew :vault-sdk:compileDebugKotlin detektMain`.
- [ ] 3.2 (implementer) [`kotlin-coroutines`, `design-patterns`, `sdk-api-change`] Add public `VaultState.Initializing` (KDoc: initial value while the SDK inspects the device). Add internal `VaultStateMachine` (sole writer of the state; one function per transition; invalid calls are no-ops that return `false`). Make `DefaultKyuriVault` take `VaultDispatchers` and `VaultClock` in an internal constructor, own `vaultScope` (`SupervisorJob` + `default`), start in `Initializing` and run `initialize()` on `io`, which moves to `NotCreated` when no vault files exist (design D3).

  Unit tests with `runTest` and `StandardTestDispatcher`:
  - the state is `Initializing` before the scheduler runs and `NotCreated` after `advanceUntilIdle()`;
  - calling the `NotCreated` transition twice is a no-op;
  - a transition that is invalid from `Initializing` leaves the state unchanged.

  Verify with `./gradlew :vault-sdk:testDebugUnitTest`.
- [ ] 3.3 (implementer) [`kotlin-coroutines`, `design-patterns`] Make `KyuriVault.create` return one instance per process through internal `VaultInstanceHolder`, which keeps only `context.applicationContext` and offers an internal `resetForTest()`. Update the KDoc of `create` (main-safe, single instance, application context only).

  Unit tests through the holder's internal factory, resetting in `@BeforeEach`:
  - two calls return the same instance;
  - concurrent first calls from several threads create exactly one instance.

  Verify with `./gradlew :vault-sdk:testDebugUnitTest`.
- [ ] 3.4 (implementer) [`kotlin-coroutines`] Update the instrumented tests in `vault-sdk/src/androidTest`:
  - `KyuriVault.create` on the main thread under `StrictMode.ThreadPolicy` with disk reads and writes detected and `penaltyDeath` raises no violation;
  - `state` settles from `Initializing` to `NotCreated` on a clean install (wait with a timeout for the first value that is not `Initializing`);
  - `create(applicationContext)` and `create(activityContext)` return the same instance.

  Verify with `./gradlew :vault-sdk:connectedDebugAndroidTest` on an emulator (or report that none was available, so CI runs it).
- [ ] 3.5 (implementer) [`sdk-api-change`] Regenerate the dump with `./gradlew updateKotlinAbi`. Verify that the diff of `vault-sdk/api/vault-sdk.api` adds only `VaultState$Initializing` and that `./gradlew checkKotlinAbi` passes. Change the `VaultState.Initializing` row of "Implementation status" in `oss-sdk-api.md` to "In code", and the `KyuriVault.create` row note to "Single instance per process".
- [ ] 3.6 (orchestrator) [`kotlin-coroutines`, `design-patterns`, `anr-audit-and-fix`] Review the SDK diff against `sdk-concurrency` ("One vault instance per process"), `pin-and-unlock` ("Initialization state", "Operations in the wrong state") and `sdk-boundary` ("Initial vault state", "No replaceable security dependencies"); report the checklists applied.
- [ ] 3.7 Verification: `./gradlew :vault-sdk:assembleDebug :vault-sdk:testDebugUnitTest :vault-sdk:lint detektMain checkKotlinAbi`

## 4. App: handle `Initializing`

- [ ] 4.1 (implementer) [`compose-screen`] Add the `VaultState.Initializing` branch to the `when` in `MainActivity`'s placeholder: an empty, neutral `Box`, with no new strings. Keep `FLAG_SECURE` before `setContent`. Verify with `./gradlew :app:assembleDebug :app:lint` and, with an emulator, `:app:connectedDebugAndroidTest`, where `MainActivitySecureFlagTest` still passes.
- [ ] 4.2 Verification: `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lint checkForbiddenDependencies checkNoInternetPermission`

## 5. Integration

- [ ] 5.1 (orchestrator) Run `openspec validate engineering-standards-alignment --strict` and `./gradlew verifyLocal`; done when both pass.
- [ ] 5.2 (orchestrator) Check `review.md` section 7 against the final diff: every finding is either implemented here or specified with its target change named in `oss-sdk-api.md` "Implementation status" or `design.md`.

## Workflow follow-up

- The user reviews the diff; no commit is made without explicit approval.
- After the pull request has all six CI jobs green, run `openspec verify` and archive the change. Archiving syncs the deltas into `openspec/specs/`, which adds the new `sdk-concurrency` spec.
