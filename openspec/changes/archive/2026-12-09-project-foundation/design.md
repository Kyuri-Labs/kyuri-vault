# Design

## Context

The repository holds only `docs/`, `openspec/`, `.claude/`, `CLAUDE.md` and `.gitignore`; there is no Gradle project and no commit yet. Versions, plugin names, module names, packages and the six CI jobs are already fixed in `docs/architecture/oss-tech-stack.md`. Several versions there are "latest compatible" (KSP, Compose BOM, Navigation, MockK, serialization, JUnit, AndroidX Test, gitleaks, the API validator) and must be confirmed against official pages before the first sync. The main developer machine is Windows; CI runs on Linux.

## Goals / Non-Goals

**Goals:**
- A build where the module boundary, the public API surface and the platform security baseline are enforced by tools, not by review alone.
- One convention-plugin layer so later changes add dependencies without re-configuring modules.
- A first commit where all six CI jobs are green.

**Non-Goals:**
- Any runtime behavior beyond `state = NotCreated` and an empty shell screen.
- Final module layout for flavors (an OSS-only build is enough now).
- Performance or coverage budgets (they arrive with real code).

## Decisions

### D1. What lives where
- `:vault-sdk` (`com.kyuri.vault`): public `KyuriVault` interface with `state: StateFlow<VaultState>` and `companion fun create(context: Context): KyuriVault`; public `VaultState` with only `NotCreated` for now; internal `DefaultKyuriVault` in `com.kyuri.vault.internal`. Depends on `kotlinx-coroutines-core` only (for `StateFlow`).
- `:app` (`com.kyuri.vault.app`): `@HiltAndroidApp` `KyuriVaultApp`, a Hilt module that provides the singleton `KyuriVault` via `KyuriVault.create(context)`, `MainActivity` (Compose, `FLAG_SECURE` set in `onCreate` before `setContent`) showing a placeholder that reads `state`, manifest without `INTERNET`, `allowBackup="false"`, `dataExtractionRules` and `fullBackupContent` excluding all domains, `app_name` in `values/` and `values-en/`.
- **App dependencies:** Compose BOM + Material 3, `activity-compose`, `lifecycle-runtime-compose`, Hilt (KSP). None of them is a crypto, database or network library.

### D2. Walking-skeleton API instead of the full catalog
Only `KyuriVault.state`, `KyuriVault.create(context)` and `VaultState.NotCreated` are made public now. The full section 3.1 shape (`VaultConfig`, `Locked`, `Unlocked`, sub-components) needs types that belong to later changes (`SecurityPolicy`, `VaultClock`, `Lockout` semantics).
- *Alternative:* declare the full catalog with `TODO()` bodies. Rejected: it freezes an API dump full of unimplemented contracts and makes `checkKotlinAbi` meaningless until change 5.
- *Consequence:* later changes add members and the `config` parameter, regenerating the dump each time. That is acceptable before 1.0; `oss-sdk-api.md` gains a short "Implementation status" section listing what is already public, so the catalog remains the target.

### D3. Convention plugins in an included build
`build-logic/convention` is an included build (`pluginManagement { includeBuild("build-logic") }`) with precompiled Kotlin plugins that read the version catalog:
- `kyuri.android.library`: AGP library, `org.jetbrains.kotlin.android` (built-in Kotlin opted out, D4), JVM toolchain 17, min/compile SDK, `explicitApi()` strict, Lint `warningsAsErrors`, JUnit 5 via the `de.mannodermaus.android-junit5` plugin, AndroidX test runner.
- `kyuri.android.application`: AGP application, `org.jetbrains.kotlin.android` (D4), toolchain 17, SDK levels, Compose, the forbidden-dependency check and the `INTERNET` permission check (D5).
- `kyuri.quality`: detekt with the shared `config/detekt/detekt.yml` and baseline, applied to both modules.
- *Alternative:* `subprojects {}` blocks in the root build. Rejected: harder to test, configuration-on-demand unfriendly and not what the stack document fixes.

### D4. ABI validation built into the Kotlin Gradle plugin
Use the ABI validation built into KGP 2.4: `kotlin { @OptIn(ExperimentalAbiValidation::class) abiValidation() }` in `kyuri.android.library`. Its real tasks, per the official page (kotlinlang.org, "Binary compatibility validation in the Kotlin Gradle plugin", updated 2026-04-28), are **`checkKotlinAbi`** (compares with the reference dump; runs automatically as part of `check`) and **`updateKotlinAbi`** (regenerates the dump). CI, `verifyLocal` and all docs use these names; no `apiCheck`/`apiDump` aliases are added. The dump lives under `vault-sdk/api/`; its exact file name is whatever KGP writes and is recorded in `oss-tech-stack.md` after the first `updateKotlinAbi`.
- **Outcome of implementation (2026-12-09), decided by the user:** under AGP 9.5.1 built-in Kotlin neither validator works for the Android library. KGP `abiValidation()` registers its tasks but `checkKotlinAbi`/`updateKotlinAbi` fail with "Cannot query the value of this provider because it has no value available" and write no dump; the standalone `binary-compatibility-validator` 0.18.2 registers no tasks because it waits for the `kotlin-android` plugin. The project therefore **opts out of built-in Kotlin** (`android.builtInKotlin=false` plus `android.newDsl=false`, which AGP requires before it accepts the separate Kotlin plugin; both print deprecation warnings that are intentionally left visible) and both convention plugins apply `org.jetbrains.kotlin.android` 2.4.21; KGP `abiValidation()` stays, with the task names above. Discarded alternatives: own `apiDump`/`apiCheck` tasks on `org.jetbrains.kotlin:abi-tools` (custom code on an experimental API) and postponing the ABI check (leaves RNF-12 unenforced). Recorded as decision D7 and as a risk in `docs/architecture/oss-tech-stack.md`. The opt-out must also be shown to work with Hilt/KSP, Compose and detekt (group 4).
- **Follow-up (tracked):** return to AGP built-in Kotlin as soon as KGP ABI validation supports Android libraries under it, and in any case before upgrading to an AGP version that removes `android.builtInKotlin=false` or `android.newDsl=false`. Every AGP and KGP upgrade (including Dependabot pull requests) is reviewed against this note.

### D5. Boundary guards in the build
- **Forbidden dependencies:** `kyuri.android.application` registers a `checkForbiddenDependencies` task, wired into `check`, that inspects only the dependencies declared directly in `:app` configurations (project dependencies excluded) and fails on the groups `net.zetetic`, `androidx.room`, `androidx.sqlite`, `com.squareup.okhttp3`, `org.bouncycastle`, `com.lambdapioneer.argon2kt` and `com.google.crypto.tink`. Inspecting the resolved classpath would wrongly reject SQLCipher arriving transitively through `:vault-sdk`.
- **Internal imports:** detekt `ForbiddenImport` with `com.kyuri.vault.internal.*`, active for `:app` sources. `internal` visibility already blocks use from another module; the import rule also catches package-level misuse and makes the intent explicit.
- **No `INTERNET`:** a `checkNoInternetPermission` task in the application plugin reads the merged manifest of every app variant (not the `androidTest` manifests) and fails if `android.permission.INTERNET` is present; wired into `check` and also run as a named CI step (D7). In the OSS, SSL pinning is only an SDK library capability tested with MockWebServer on the JVM, which needs no Android permission.
- *Alternative:* rely on code review. Rejected: RNF-11 asks for a structural guarantee.

### D6. detekt only, no Spotless/ktlint for now
detekt 2.0.0-alpha.7 (plugin id `dev.detekt`) with its formatting rule set covers style. alpha.7 replaces the alpha.4 named in the stack document: alpha.4 was built against AGP 9.2.1 and needed built-in Kotlin disabled on AGP 9, while alpha.7 is built against KGP 2.4.21 and AGP 9.5.3. Adding Spotless + ktlint would duplicate rules and add a second alpha-sensitive tool. If detekt 2 alpha breaks with AGP 9, the documented fallback (ktlint via Spotless) replaces it in this same change and the decision is written into `oss-tech-stack.md`.

### D7. CI layout
One workflow `.github/workflows/ci.yml`, triggered on `pull_request` and `push` to `main`, `permissions: contents: read`, concurrency per ref, Temurin 17 and `gradle/actions/setup-gradle` caching. Jobs:
1. `build`: `assembleDebug` for both modules.
2. `test`: `testDebugUnitTest`.
3. `lint`: `lint`, `detekt`, `checkForbiddenDependencies` and, as its own named step, `checkNoInternetPermission`.
4. `api-check`: `checkKotlinAbi`.
5. `secrets`: gitleaks 8.30.1 binary downloaded from the official release and verified against its published checksums, run with `fetch-depth: 0` and the repo's `.gitleaks.toml`. The binary is used instead of `gitleaks-action` to avoid that action's license requirement for organization accounts.
6. `instrumented`: `reactivecircus/android-emulator-runner`, matrix API 30 and 36, `x86_64`, `connectedDebugAndroidTest`, KVM enabled on the Ubuntu runner.
Every action is pinned to a full commit SHA with the version in a comment (verified 2026-12-09): `actions/checkout` v7.0.1 `3d3c42e5aac5ba805825da76410c181273ba90b1`, `actions/setup-java` v6.3.0 `d1374f8ac74474200d16ef8ecee22c7ae7a51880`, `gradle/actions/setup-gradle` v6.4.1 `8da46b539cd8fe6ab27ca75128919a18d757604c`, `reactivecircus/android-emulator-runner` v2.38.0 `a421e43855164a8197daf9d8d40fe71c6996bb0d`, `actions/cache` v6.1.0 `55cc8345863c7cc4c66a329aec7e433d2d1c52a9`. Dependabot updates them. A root task `verifyLocal` aggregates `assembleDebug testDebugUnitTest lint detekt checkForbiddenDependencies checkNoInternetPermission checkKotlinAbi` for the single local command.

### D8. gitleaks locally
A versioned `.githooks/pre-commit` script runs `gitleaks protect --staged` (or `gitleaks git --staged` depending on the installed version), enabled with `git config core.hooksPath .githooks`; `CONTRIBUTING.md` documents installing gitleaks and enabling the hook. *Alternative:* the `pre-commit` Python framework. Rejected: adds a Python dependency to an Android project.

### D9. Verified versions (2026-12-09)
Checked against Google Maven, Maven Central, the Gradle Plugin Portal and the projects' GitHub tags. The catalog contains only libraries used by this change.

| Item | Version | Note |
|---|---|---|
| Gradle | 9.6.0 | AGP 9.5 minimum and default |
| AGP | 9.5.1 | 9.5.3 exists; kept at the documented 9.5.1, Dependabot proposes patches |
| Kotlin | 2.4.21 | Closed decision (2.5.0 is out) |
| KSP | 2.3.15 | KSP is versioned independently of Kotlin since 2.3.0 |
| Hilt | 2.61 | Upgraded from the documented 2.59.2 during implementation (user decision): 2.59.2 bundles kotlin-metadata-jvm 2.2.20 and fails on Kotlin 2.4 metadata ("maximum supported version is 2.3.0"); 2.61 bundles 2.3.21 and builds |
| Compose BOM | 2026.09.00 (Compose 1.12.1) | Last BOM compatible with compileSdk 37.0: Compose 1.13 (BOM 2026.11.00+) requires compileSdk 37.1 |
| activity-compose | 1.13.0 | minCompileSdk 36 |
| lifecycle-runtime-compose | 2.11.1 | |
| kotlinx-coroutines | 1.11.0 | core + test |
| JUnit Jupiter | 5.14.5 | Latest 5.x, as documented ("JUnit 5"); JUnit 6 is out and left for a separate decision |
| android-junit5 plugin | 2.0.2 | Supports AGP 9 |
| AndroidX Test runner / core / ext-junit / espresso | 1.7.0 / 1.7.0 / 1.3.0 / 3.7.0 | |
| detekt | 2.0.0-alpha.7 | See D6 |
| gitleaks | 8.30.1 | CI binary and local hook |

Dependabot must not bump the Compose BOM past 2026.09.x while compileSdk is 37.0: `dependabot.yml` ignores `androidx.compose:compose-bom` versions `>= 2026.11.00` until compileSdk moves to 37.1, which is a decision for the user.

## Risks / Trade-offs

- [detekt 2 alpha incompatible with AGP 9] → fall back to ktlint via Spotless (D6) and document it.
- [AGP removes the built-in Kotlin opt-out before KGP ABI validation supports built-in Kotlin] → follow-up note in D4; AGP bumps reviewed against it; risk recorded in `oss-tech-stack.md`.
- [Compose BOM pinned below latest because of compileSdk 37.0] → Dependabot ignore rule (D9); moving to compileSdk 37.1 is a separate user decision.
- [android-junit5 plugin lags behind AGP 9.5] → keep JUnit 4 for unit tests in this change only if no compatible plugin release exists, and record it as a deviation for review.
- [Emulator jobs are slow and flaky on hosted runners] → cache AVD snapshots, one retry on emulator boot only, never on test failures.
- [Walking-skeleton API means several `.api` regenerations] → accepted before 1.0; each regeneration is reviewed by the orchestrator.
- [Windows line endings break `gradlew` on Linux CI] → `.gitattributes` with `gradlew text eol=lf` and `*.bat text eol=crlf`.

## Migration Plan

Greenfield: no data or users. The change ends with the first commit on a branch and a pull request whose six jobs are green; rollback is deleting the branch.

## Repository identity

`LICENSE` is MIT with the line `Copyright (c) 2026 Kyuri Labs`; `README.md` names "Kyuri Labs" as author.
