# Tasks

Tasks tagged `[crypto review]` touch keys, Keystore, KDF or encryption. The implementer writes them, the orchestrator reviews them line by line with the `android-security-review` checklist, and their expected test values come only from the sources in design D11.

Skills per task are named in brackets; the implementer loads them before starting (`.claude/agents/implementer.md`).

## 1. Dependencies and public types

- [x] 1.1 (implementer) Add `argon2kt` 1.6.0, `sqlcipher-android` 4.21.0 and `androidx.sqlite:sqlite` (the latest stable 2.7.x, at least the 2.7.0 that sqlcipher-android requires) to the catalog and to `:vault-sdk` as `implementation`. Verify each version against Maven Central / Google Maven on the day, and record the date in `oss-tech-stack.md` §3. Verify `checkForbiddenDependencies` still passes and `:app` declares none of them.
- [x] 1.2 (implementer) [`sdk-api-change`, `design-patterns`] Add public `VaultResult`, `VaultError` (the entries of design D9) and `StorageProblem`. Unit tests: `toString()` of every error contains only its name and public fields.
- [x] 1.3 (implementer) [`sdk-api-change`, `kotlin-coroutines`] Add public `SecretValue` per design D9. Unit tests:
  - the `secrets-and-clipboard` scenarios "Safe toString", "Wrap clears source", "Double close", "Read after close" (message without secret characters) and "Close during read";
  - for "Close during read", a reader holding the value on one thread while `close()` is called on another; the close returns only after the read and leaves zeros.
- [x] 1.4 (implementer) [`sdk-api-change`] Add public `SecurityPolicy`, `KdfParams`, `AutoLockTimeout` and `ClipboardTimeout` with `DEFAULT`, `EXPORT_DEFAULT` and `MINIMUMS` (= `DEFAULT`), validated in `init` per the `security-settings` delta. Unit tests:
  - every scenario of the delta;
  - one test per rule at its limit and one step past it.
- [x] 1.5 (implementer) [`sdk-api-change`, `kotlin-coroutines`] Add public `VaultConfig` (structural equality, design D9) and change `KyuriVault.create(context, config = VaultConfig())`. `VaultInstanceHolder` stores the config. The KDoc of `create` and `VaultConfig` says the `IllegalStateException` is a programming error.
  - Unit tests for every scenario of "Fixed vault configuration" and "Structural configuration equality": equal but distinct objects with equal hash codes, one lockout wait different, database name different, `kdf` iterations different.
  - A reflection test that fails if any `VaultConfig`, `SecurityPolicy` or `KdfParams` property is an array.
  - Update `KyuriVaultInstrumentedTest` for the new signature.
- [x] 1.6 (implementer) [`sdk-api-change`] Run `updateKotlinAbi`. Then:
  - verify the `.api` diff contains exactly the types of 1.2 to 1.5 and the new `create` signature;
  - add a unit contract test that reads the dump and fails on `[B`, `java/security/`, `javax/crypto/`, `argon2kt`, `net/zetetic` or `androidx/sqlite` (sdk-boundary "No key material in public signatures");
  - update `oss-sdk-api.md` "Implementation status" rows to "In code".

## 2. Cryptographic primitives

- [x] 2.1 (implementer) [crypto review] [`android-security-review`] `Hkdf` (design D3), RFC 5869 over `Mac("HmacSHA256")`. Unit tests:
  - RFC 5869 Appendix A cases 1 to 3 as literals with a source comment;
  - an output length of 0 and of more than 255 × 32 bytes is rejected as a programming error.
- [x] 2.2 (implementer) [crypto review] [`android-security-review`] Vendor the Wycheproof `aes_gcm_test.json` and NIST `gcmEncryptExtIV256.rsp` under `vault-sdk/src/test/resources/vectors/`, unmodified, with `SOURCES.md` (URL, commit or date, SHA-256). Add a unit test that checks the checksums.
- [x] 2.3 (implementer) [crypto review] [`android-security-review`] `AesGcm` and `FieldCipher` (design D6). Unit tests:
  - every 256-bit, 96-bit-IV, 128-bit-tag case of both vector files, with valid cases matching and invalid ones returning `IntegrityFailure`;
  - every scenario of `vault-crypto` "Field encryption format", including a blob of 28 bytes, version `0x02`, an empty value (29 bytes) and a blob moved to another entry or column;
  - every scenario of "Random IV on every encryption" (design D11): same plaintext twice, rewrite gets a new IV, 100 000 distinct IVs, the interface takes no IV, an AAD altered in each byte position, and a blob truncated by 1, 16 and all-but-28 bytes, all returning `IntegrityFailure`. The same IV and AAD tests apply to the wrapped Vault Key (2.6).
- [x] 2.4 (implementer) [crypto review] [`android-security-review`, `kotlin-coroutines`] `Argon2Kdf` (design D4) with the process-wide `Semaphore(1)`, direct buffers zeroed in `finally`, and error mapping.
  - Instrumented tests:
    - the two reference vectors of design D11;
    - the Bouncy Castle cross-check of design D11 with the project parameters (8 PIN and salt pairs); Bouncy Castle is `androidTestImplementation` only, and the dependency check fails if it reaches a non-test configuration;
    - two concurrent derivations never overlap (record start and end on both, with a gate);
    - cancellation while waiting for the semaphore and while running propagates `CancellationException` and leaves zeroed buffers.
  - Unit tests through an internal seam over the native call:
    - code `-22`, code `1003` and `OutOfMemoryError` from `allocateDirect` map to `InsufficientMemory`;
    - another code propagates;
    - the parameters passed always equal the policy's.
- [x] 2.5 (implementer) [crypto review] [`android-security-review`] `DeviceSecretKey` (design D5). Instrumented tests:
  - every scenario of `vault-crypto` "Device-bound secret";
  - non-exportability (`getEncoded()` returns null);
  - the hardware security level asserted only when `KeyInfo` reports secure hardware;
  - the StrongBox fallback path, by forcing the retry through an internal flag;
  - a deleted key gives `KeyInvalidated`;
  - the key is created with `setUnlockedDeviceRequired(true)` (design D12), works on an unlocked device, and the locked-device test of D12 returns `VaultError.Locked` (or is skipped with a reported reason where the emulator cannot be locked).

  Clean the alias in `@After`.
- [x] 2.6 (implementer) [crypto review] [`android-security-review`] `VaultKeyWrapper`, `VaultKeyHolder` and `KeyHierarchy` (design D3, D7). The tests follow every scenario of "Key derivation labels" and "Vault Key wrapping".
  - Unit tests, with a fake device secret for the KEK inputs:
    - round trip;
    - wrong PIN secret or wrong device secret gives `IntegrityFailure`;
    - each of the 61 wrapped bytes flipped in turn gives `IntegrityFailure`;
    - DB key ≠ field key ≠ VK;
    - release zeroes the buffer, and use after release throws.
  - Instrumented test: the full chain PIN → Argon2id → Keystore → KEK → wrap/unwrap.
- [x] 2.7 (implementer) [crypto review] [`android-security-review`] `RawDatabaseKey` and `SqlCipherFactory` (design D8).
  - Unit test: the 67-byte layout from a fixed 32-byte input (expected bytes written by hand in the test), and the source array zeroed.
  - Instrumented tests: every scenario of `vault-crypto` "Database key form" (raw accepted through `PRAGMA key = "x'…'"` on a separate connection, the same bytes as a passphrase rejected, a wrong key gives `Storage(DATABASE)`, the key zeroed after close), and the open time logged in the test report against RNF-18.
- [x] 2.8 (orchestrator) [`android-security-review`, `kotlin-coroutines`, `design-patterns`] Line-by-line review of groups 1 and 2 against `vault-crypto`, `sdk-boundary`, `security-settings` and design D3 to D9; check the vector provenance (`vault-crypto` "Independent test vectors"); report the checklists applied.
- [x] 2.9 Verification: `./gradlew verifyLocal` and `./gradlew :vault-sdk:connectedDebugAndroidTest` on an API 30 emulator.

## 3. Release build

- [x] 3.1 (implementer) [crypto review] Enable R8 on `:app` release (design D2) with an app `proguard-rules.pro` that names no SDK, argon2kt or SQLCipher class. Add `vault-sdk/consumer-rules.pro` (argon2kt and SQLCipher JNI keeps, `-assumenosideeffects` for `android.util.Log`) and declare it in `consumerProguardFiles`. Every rule has a comment naming the native or reflective access it protects and where it is. Verify `./gradlew :app:assembleRelease`.
- [x] 3.2 (implementer) Add `assembleRelease` to the CI `build` job and to `verifyLocal`. Update README. Verify that the workflow YAML parses and that `verifyLocal --dry-run` lists `:app:assembleRelease`.
- [x] 3.3 (orchestrator) Install the `r8-analyzer` skill in `.claude/skills/` from the same official source as `anr-audit-and-fix`; update `multi-agent-workflow.md` §6 from "Install in change 2" to installed.

- [x] 3.4 (implementer) CI `instrumented` retry (design D2, quality-gates "Instrumented tests on the minimum and a recent API level"): marker file as the first script command, `continue-on-error` on the first emulator step, and a second identical step that runs only if the first failed and the marker is missing. A final step fails the job if the last attempt failed. Verify that the YAML parses and that the step logic is correct for the three cases (emulator fails then works, fails twice, test fails).

## 4. Minified proof

- [x] 4.1 (implementer) [crypto review] Spike (design D1): create `:vault-sdk-r8test` with `androidTest { enableMinification = true }`, `testProguardFiles` and `androidTestImplementation(project(":vault-sdk"))`, plus `-Xfriend-paths` so its androidTest can call one `internal` SDK function. Then verify all three:
  - it compiles;
  - R8 runs on the androidTest variant;
  - a trivial test calling the internal function passes on an emulator.

  Report the exact Gradle configuration and the mapping file path. **If any step fails, stop and report to the orchestrator with the failure and possible alternatives; do not change the SDK's visibility or public API.**
- [x] 4.2 (implementer) [crypto review] Write `r8-test-rules.pro` with only test and test-framework rules, and a header comment stating the rule of design D1.
- [x] 4.3 (implementer) [crypto review] Minified test: every scenario of quality-gates "Consumer rules proven on minified code":
  - Argon2id 256 KiB reference vector;
  - one NIST AES-256-GCM vector;
  - a SQLCipher database opened with a raw key, one row written and read;
  - `Class.forName` of an SDK internal throws `ClassNotFoundException`.

  Verify with `./gradlew :vault-sdk-r8test:connectedDebugAndroidTest` on an emulator, and that the mapping file exists.
- [x] 4.4 (implementer) Make sure the CI `instrumented` job runs the new module's tests on both API levels (it runs `connectedDebugAndroidTest` for every module); apply detekt and lint to the new module through the existing conventions.
- [x] 4.5 (implementer) Add a Gradle check `checkR8TestRules`, run by `verifyLocal` and the `lint` job, that fails if any `-keep`/`-keepclass*` in `r8-test-rules.pro` targets a package other than `com.kyuri.vault.r8test`, `org.junit`, `junit` or `androidx.test`. Prove it fires with a temporary rule that keeps `com.kyuri.vault.**`, then revert.
- [x] 4.6 (orchestrator) [`r8-analyzer`] Review `consumer-rules.pro`, `r8-test-rules.pro` and the app rules; confirm that no rule exists only to make the test pass.

## 5. Coverage gate

- [x] 5.1 (implementer) Add the `kyuri.coverage` convention (design D10): JaCoCo unit and androidTest coverage on `:vault-sdk` debug, `vaultSdkCoverageReport` and `vaultSdkCoverageVerification` (LINE ≥ 0.80, exclusions only `R`, `BuildConfig`, `*$WhenMappings`). Prove the gate by running it with the threshold temporarily at 0.99 (fails) and back at 0.80.
- [x] 5.2 (implementer) Run the gate in the CI `instrumented` job for API 36 only, after the tests. Document the local command in README. Verify that the YAML parses.

## 6. Documentation

- [x] 6.1 (implementer) [crypto review] `oss-local-database.md` §2: the construction table of design D3 (salt, `device_secret` label, KEK HKDF inputs, wrapped VK format and AAD), `kyuri_vault_pin_v1` usable only while the device is unlocked (design D12, including the no-lock-screen limitation), the random-IV rule, and the `SecretKeySpec` residual risk of design D6. Also state, from the 2.8 review: the `ver` inside the field AAD is the single byte `0x01` (not the text "1"), and `entry_id`/`column` never contain `:`; `SQLiteFullException` on open still maps to `Storage(DATABASE)` and becomes `DISK_FULL` with the Room open path of change 4.
- [x] 6.2 (implementer) `oss-tech-stack.md`:
  - §3: versions and dates;
  - the new module `:vault-sdk-r8test` in the repository structure;
  - JaCoCo and the gate in §5;
  - §10: the coverage gate and R8 marked done in this change.

  Also add to §10 the full release smoke test as a deferred item: "Change 3: on the minified app, create a vault and unlock it. Change 4: also read an entry".
- [x] 6.3 (implementer) `traceability.md`: the capability `vault-crypto` and the requirements added or modified in this change. Close the RNF-12 "typed results" gap and the RNF-15 coverage gap. Verify every requirement header of the change's deltas appears.
- [x] 6.4 (orchestrator) Review the documentation diff against the specs; done when no document contradicts a scenario.

## 7. Integration

- [x] 7.1 (orchestrator) Run `openspec validate encryption-and-keys --strict`, `./gradlew verifyLocal`, the instrumented tests of all modules on API 30 locally, and the coverage gate with a device; done when all pass.

## Workflow follow-up

- The user reviews the diff; no commit is made without explicit approval.
- After the pull request has every CI job green, run `openspec verify` and archive the change.
