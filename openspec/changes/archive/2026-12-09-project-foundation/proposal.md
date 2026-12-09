# Proposal

## Why

The repository only holds documentation: there is no Gradle project, no module boundary and no CI. Every later change (crypto and keys, create/unlock, entries) needs a build that already enforces the `:vault-sdk` / `:app` split, the strict public API and the security checks, so they are in place before the first line of security code is written (oss-tech-stack.md, section 9).

## What Changes

- Gradle 9.6.0 project with two modules, `:vault-sdk` (Android library, `com.kyuri.vault`) and `:app` (Android application, `com.kyuri.vault.app`, `applicationId` `com.kyuri.vault`), minSdk 30, target/compile 37, JDK 17, AGP 9.5.1 with Kotlin 2.4.21 through the `org.jetbrains.kotlin.android` plugin (AGP built-in Kotlin opted out so ABI validation works; see design D4).
- `gradle/libs.versions.toml` as the single source of versions, holding only what this change uses; "latest compatible" versions are verified against official pages before the first sync.
- `build-logic/` included build with the convention plugins `kyuri.android.library`, `kyuri.android.application` and `kyuri.quality`.
- `:vault-sdk` with strict `explicitApi()`, Android Lint `warningsAsErrors`, and a versioned ABI dump under `vault-sdk/api/` checked by the Kotlin Gradle plugin ABI validation (`checkKotlinAbi`, regenerated with `updateKotlinAbi`).
- Boundary guards: the app cannot depend on crypto, database or network libraries and cannot import `com.kyuri.vault.internal.*`.
- detekt 2.0.0-alpha.7 on both modules; gitleaks in CI plus a versioned pre-commit hook; Dependabot for Gradle and GitHub Actions.
- A dedicated CI check that fails if the app's merged manifest contains `android.permission.INTERNET`. In the OSS, SSL pinning is only an SDK library capability tested with MockWebServer.
- GitHub Actions CI with six jobs: `build`, `test`, `lint`, `api-check`, `secrets`, `instrumented` (emulator API 30 and 36).
- Walking skeleton of the public API: `KyuriVault.create(context)` returning an instance whose `state` is `VaultState.NotCreated`. No security logic.
- App shell: Hilt `Application` that creates the single `KyuriVault`, one Compose `Activity` with `FLAG_SECURE`, `allowBackup="false"`, data extraction rules that exclude everything, no `INTERNET` permission, and `app_name` in `values/` (Spanish) and `values-en/` (English).
- Repository files: `LICENSE` (MIT, `Copyright (c) 2026 Kyuri Labs`), `README.md` (author "Kyuri Labs"), `SECURITY.md`, `CONTRIBUTING.md`.

Requirements covered: RNF-05, RNF-06, RNF-07, RNF-10, RNF-11, RNF-12 (the `explicitApi()` part), RNF-16, RNF-20, RNF-22 (resource setup). No HU is completed by this change; it is the base for all of them.

**Public API:** yes. It introduces the first public declarations, a subset of section 3.1 of `docs/architecture/oss-sdk-api.md`; that document gains an implementation status note and the `.api` file is created. **Closed decisions:** none changed.

**Out of scope:** any security logic (keys, Keystore, Argon2id, SQLCipher, PIN, attempts), Room and the database, `SecurityPolicy`, `VaultConfig`, every SDK sub-component other than `state`, real screens and navigation, the threat model, coverage gate for RNF-15, `verification-metadata.xml`, the CycloneDX SBOM and release signing (each deferred to a named later change, see `oss-tech-stack.md` section 10), and publishing the SDK to Maven.

## Capabilities

### New Capabilities
- `sdk-boundary`: how the `:vault-sdk` / `:app` split and the SDK public surface are enforced by the build (module dependencies, `explicitApi()`, API dump, forbidden app dependencies and imports), plus the app's platform security baseline (`FLAG_SECURE`, no backup, no `INTERNET`).
- `quality-gates`: the checks every change must pass locally and in CI (build, unit and instrumented tests, Android Lint, detekt, `checkKotlinAbi`, the `INTERNET` permission gate, gitleaks) and how they are run.

### Modified Capabilities
- None. `pin-and-unlock`, `entries`, `secrets-and-clipboard`, `password-generator`, `security-settings` and `backup-and-wipe` keep their requirements; this change only exposes the initial `NotCreated` state they build on.

## Impact

- New: `settings.gradle.kts`, root `build.gradle.kts`, `gradle.properties`, Gradle wrapper, `gradle/libs.versions.toml`, `build-logic/`, `vault-sdk/`, `app/`, `config/detekt/`, `.github/workflows/ci.yml`, `.github/dependabot.yml`, `.githooks/pre-commit`, `.gitleaks.toml`, `.gitattributes`, `LICENSE`, `README.md`, `SECURITY.md`, `CONTRIBUTING.md`.
- Updated: `docs/architecture/oss-sdk-api.md` (implementation status), `docs/architecture/oss-tech-stack.md` (verified versions, ABI validation, detekt decision, deferred items).
- Dependencies introduced: AGP, Kotlin, KSP, Hilt, Compose BOM + Material 3, AndroidX Activity/Lifecycle, `kotlinx-coroutines`, JUnit 5 (android-junit5 plugin), AndroidX Test, detekt (ABI validation is built into the Kotlin Gradle plugin). No crypto, database or network library yet.
- Developer machines need JDK 17 and the Android SDK 37; CI uses Temurin 17 and emulators for API 30 and 36.
