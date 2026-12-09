# Tasks

No task in this change touches keys, Keystore, PIN, KDF, encryption or attempts, so none carries the "[crypto review]" tag.

## 1. Versions and Gradle skeleton

- [x] 1.1 (orchestrator) Verify every version to be pinned against Google Maven, Maven Central, the Gradle Plugin Portal and official pages; done when the verified list with date (design D9) is written into `docs/architecture/oss-tech-stack.md`
- [x] 1.2 (implementer) Create `settings.gradle.kts` (modules `:app`, `:vault-sdk`, `includeBuild("build-logic")`, repositories), root `build.gradle.kts`, `gradle.properties`, Gradle 9.6.0 wrapper (with `distributionSha256Sum`) and `.gitattributes` (`gradlew` LF, `*.bat` CRLF); verify `./gradlew help` succeeds
- [x] 1.3 (implementer) Create `gradle/libs.versions.toml` with exactly the versions of design D9 used by this change; verify `./gradlew help` resolves the catalog
- [x] 1.4 Verification: `./gradlew help`

## 2. Convention plugins

- [x] 2.1 (implementer) Create the `build-logic/convention` included build and the `kyuri.android.library` plugin (`org.jetbrains.kotlin.android` with `android.builtInKotlin=false`, toolchain 17, minSdk 30, compileSdk 37, strict `explicitApi()`, KGP `abiValidation()`, Lint `warningsAsErrors`, JUnit 5 via android-junit5, AndroidX test runner); verify with a module that applies it
- [x] 2.2 (implementer) Create the `kyuri.android.application` plugin (SDK levels 30/37/37, Compose, toolchain 17); verify `:app:assembleDebug` once the module exists
- [x] 2.3 (implementer) Create the `kyuri.quality` plugin with detekt 2.0.0-alpha.7 and the shared `config/detekt/detekt.yml` (including `ForbiddenImport` for `com.kyuri.vault.internal.*` in app sources); verify `./gradlew detekt` runs on both modules. If detekt cannot run, stop and report so the orchestrator applies the D6 fallback
- [x] 2.4 Verification: `./gradlew assembleDebug detekt`

## 3. SDK walking skeleton

- [x] 3.1 (implementer) Create `:vault-sdk` (namespace `com.kyuri.vault`) applying `kyuri.android.library` and `kyuri.quality`, with public `KyuriVault` (`state`, `create(context)`), public `VaultState.NotCreated` and internal `DefaultKyuriVault` in `com.kyuri.vault.internal`; verify `:vault-sdk:assembleDebug`
- [x] 3.2 (implementer) Add a unit test asserting `state.value == VaultState.NotCreated` and an instrumented test doing the same with a real `Context`; verify `:vault-sdk:testDebugUnitTest` (and `:vault-sdk:connectedDebugAndroidTest` when an emulator is available)
- [x] 3.3 (implementer) Confirm strict explicit API mode is active: temporarily remove a visibility modifier, check that `:vault-sdk:compileDebugKotlin` fails, revert, and include the error output in the task report
- [x] 3.4 (implementer) Generate the ABI dump with `./gradlew updateKotlinAbi` and report the exact file path KGP writes under `vault-sdk/api/`; verify `./gradlew checkKotlinAbi` passes, fails after adding a temporary public function, and passes again after reverting. If no dump is produced for the Android library, stop and report (design D4 fallback)
- [x] 3.5 (orchestrator) Record the real dump path in `oss-tech-stack.md` and add the "Implementation status" section to `docs/architecture/oss-sdk-api.md` listing `KyuriVault.state`, `KyuriVault.create(context)` and `VaultState.NotCreated`; verify the names match the dump
- [x] 3.6 (orchestrator) Review the SDK diff and the ABI dump against the `sdk-boundary` spec
- [x] 3.7 Verification: `./gradlew :vault-sdk:assembleDebug :vault-sdk:testDebugUnitTest :vault-sdk:lint checkKotlinAbi`

## 4. App shell and boundary guards

- [x] 4.1 (implementer) Create `:app` (namespace `com.kyuri.vault.app`, `applicationId` `com.kyuri.vault`) with `@HiltAndroidApp` application, a Hilt module providing the singleton `KyuriVault`, and `MainActivity` (Compose, `FLAG_SECURE` before `setContent`) showing a placeholder bound to `state`; verify `:app:assembleDebug`
- [x] 4.2 (implementer) Manifest and resources: `allowBackup="false"`, `dataExtractionRules` and `fullBackupContent` excluding all domains, no `INTERNET`, `app_name` and the placeholder text in `values/` (Spanish) and `values-en/` (English); verify `:app:lint` passes and fails when a string is missing from `values-en/`
- [x] 4.3 (implementer) Add `checkForbiddenDependencies` to `kyuri.android.application`, wired into `check` (design D5); verify it passes on the clean app and fails naming the artifact when an OkHttp dependency is added temporarily to `:app`
- [x] 4.4 (implementer) Add `checkNoInternetPermission` to `kyuri.android.application`, reading the merged manifest of every app variant (excluding `androidTest`), wired into `check`; verify it passes on the clean app and fails naming the permission when `android.permission.INTERNET` is added temporarily
- [x] 4.5 (implementer) Add an instrumented test in `:app` asserting `FLAG_SECURE` is set on `MainActivity`'s window; verify with `:app:connectedDebugAndroidTest` when an emulator is available
- [x] 4.6 (orchestrator) Review the app diff: no crypto/DB/network dependency, no `internal` import, manifest baseline per spec
- [x] 4.7 Verification: `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lint checkForbiddenDependencies checkNoInternetPermission`

## 5. Repository security and documentation

- [x] 5.1 (implementer) Add `.gitleaks.toml` (default rules, no allowlisted real secrets) and `.githooks/pre-commit` running gitleaks on staged changes; verify the hook rejects a staged dummy private key and accepts a clean commit (or, if gitleaks is not installed locally, report the script for orchestrator review)
- [x] 5.2 (implementer) Add `LICENSE` (MIT, `Copyright (c) 2026 Kyuri Labs`), `README.md` (purpose, architecture summary, author "Kyuri Labs", build and `verifyLocal` instructions), `SECURITY.md` (private vulnerability reporting, pointer to accepted risks) and `CONTRIBUTING.md` (JDK 17, Android SDK 37, enabling the hook, language policy); verify every relative link resolves
- [x] 5.3 (implementer) Add the root `verifyLocal` task aggregating `assembleDebug testDebugUnitTest lint detekt checkForbiddenDependencies checkNoInternetPermission checkKotlinAbi` and document it in `README.md`; verify `./gradlew verifyLocal` passes on a clean checkout
- [x] 5.4 Verification: `./gradlew verifyLocal`

## 6. Continuous integration

- [x] 6.1 (implementer) Create `.github/workflows/ci.yml` with the six jobs of design D7, actions pinned to the SHAs listed there, `permissions: contents: read`, concurrency per ref, a named step "No INTERNET permission" running `checkNoInternetPermission` in the `lint` job, `checkKotlinAbi` in `api-check`, and the gitleaks binary verified by checksum in `secrets`; verify the YAML parses and, if `actionlint` is available, passes it
- [x] 6.2 (implementer) Create `.github/dependabot.yml` for `gradle` and `github-actions`, weekly, ignoring `androidx.compose:compose-bom` `>= 2026.11.00` (design D9); verify the YAML parses
- [x] 6.3 (orchestrator) Review the workflow: job names match the `quality-gates` spec, no secrets used, gitleaks scans full history, the INTERNET step is present
- [x] 6.4 Verification: `./gradlew verifyLocal` locally, then a pull request where all six jobs are green

## Workflow follow-up

- The user reviews the diff and approves the first commit and the pull request (no commit is made without explicit approval).
- Run `openspec verify` against this change, then archive it once all six CI jobs are green.
