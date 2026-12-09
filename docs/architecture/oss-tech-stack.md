# Tech stack — Kyuri Vault (OSS version)

Status: draft v0.2 · Version verification date: 2026-12-09 (against Google Maven, Maven Central, the Gradle Plugin Portal and GitHub tags) · Project license: MIT (Copyright (c) 2026 Kyuri Labs)

This document sets the technologies, versions, names and packages of the OSS version. Versions were verified against each project's official pages; it is worth confirming them once more before the first `sync`, because some libraries release often.

## 1. Project identity

| Item | Value |
|---|---|
| Brand | Kyuri |
| Product | Kyuri Vault |
| GitHub repository | `kyuri-vault` |
| License | MIT |
| Root namespace | `com.kyuri.vault` |
| SDK module | `:vault-sdk` — namespace `com.kyuri.vault` (public API) and `com.kyuri.vault.internal` (non-public) |
| App module | `:app` — namespace `com.kyuri.vault.app` |
| OSS `applicationId` | `com.kyuri.vault` |
| SDK Maven coordinates (future) | `com.kyuri.vault:vault-sdk` |
| minSdk / targetSdk / compileSdk | 30 / 37 / 37 |
| App language | Spanish as primary language (resources in `values/`); English as second language (`values-en/`) |

Package rules:

- Everything public in the SDK lives in `com.kyuri.vault` and its subpackages `policy`, `setup`, `keypad`, `session`, `entries`, `secrets`, `generator`, `settings` and `backup`, as listed in `oss-sdk-api.md`.
- SSL pinning (the OkHttp client factory) is internal, so no network library type appears in a public signature and there is no public `net` subpackage.
- Everything else lives in `com.kyuri.vault.internal.*` and is marked `internal` in Kotlin. With `explicitApi()` and the Kotlin Gradle plugin ABI validation, no internal class can leak without the build failing.
- The app never imports `com.kyuri.vault.internal.*`.

## 2. Build tools

| Tool | Version | Notes |
|---|---|---|
| Gradle | 9.6.0 | Minimum required by AGP 9.5. Wrapper versioned in the repo. |
| Android Gradle Plugin (AGP) | 9.5.1 | AGP 9's built-in Kotlin is **opted out** with two `gradle.properties` flags, `android.builtInKotlin=false` and `android.newDsl=false` (AGP refuses to apply the separate Kotlin plugin while the new DSL is on), and the convention plugins apply `org.jetbrains.kotlin.android` 2.4.21, so that ABI validation works (decision D7). |
| Kotlin | 2.4.21 | 2.4.x is chosen over 2.5.0 (released on December 2, 2026) because detekt 2.x is built against Kotlin 2.4.0. Upgrade to 2.5 once detekt and KSP support it. |
| JDK | 17 | AGP 9.5 minimum. CI uses Temurin 17. |
| JUnit | 5.14.5 (Jupiter, `junit-bom`) via android-junit5 2.0.2 (plugin `de.mannodermaus.android-junit5`) | Unit tests. `junit-platform-launcher` is declared as `testRuntimeOnly`, otherwise the platform fails to start. JUnit 6 is available; moving to it is a separate decision. |
| AndroidX Test | runner 1.7.0, core 1.7.0, ext-junit 1.3.0, espresso 3.7.0 | Instrumented tests. |
| KSP | 2.3.15 | For Room and Hilt. KSP is versioned independently of Kotlin since 2.3.0; verified 2026-12-09. |
| Build Tools / NDK | 36.0.0 / 28.2.13676358 | AGP 9.5 defaults. |
| Version catalog | `gradle/libs.versions.toml` | Single source of versions. |
| Convention plugins | `build-logic/` | `kyuri.android.library`, `kyuri.android.application`, `kyuri.quality`, `kyuri.coverage` (JaCoCo, section 5). |

## 3. SDK dependencies (`:vault-sdk`)

| Function | Library | Version | Decision |
|---|---|---|---|
| Database | Room (`androidx.room`) | 2.8.5 | Room 2.x is used, not Room 3. Room 3 (`androidx.room3`) removes `SupportSQLite` and requires a `SQLiteDriver`, and SQLCipher currently integrates through `SupportOpenHelperFactory`. Migrating to Room 3 remains a future task. |
| DB encryption | `net.zetetic:sqlcipher-android` | 4.21.0 (latest on Maven Central, verified 2026-12-09) | It is Zetetic's new artifact. The old `android-database-sqlcipher` is being retired. Requires `androidx.sqlite:sqlite`. Added in change `encryption-and-keys`. |
| PIN and export KDF | `com.lambdapioneer.argon2kt:argon2kt` | 1.6.0 (latest on Maven Central, verified 2026-12-09) | MIT-licensed native Argon2 binding that uses direct buffers and allows overwriting secrets. Added in change `encryption-and-keys`; its JNI classes are protected by `@androidx.annotation.Keep`. |
| SQLite support API | `androidx.sqlite:sqlite` | 2.7.1 (latest stable 2.7.x on Google Maven, verified 2026-12-09) | Required by `sqlcipher-android` (at least 2.7.0). Declared explicitly so the version is pinned in the catalog. `implementation` of `:vault-sdk` only. |
| Field encryption | `javax.crypto` + Android Keystore | Platform | AES-256-GCM, HKDF implemented on top of the provider's HMAC-SHA256. No third-party crypto libraries. |
| Biometrics | `androidx.biometric:biometric` | 1.1.0 (stable) | 1.4.0-alpha is avoided because it is alpha. `BiometricPrompt` with `CryptoObject`. |
| Concurrency | `kotlinx-coroutines` | 1.11.0 | `core` and `android`. |
| Network with pinning | OkHttp (`com.squareup.okhttp3`) | 5.4.0 | Only for the internal `PinnedHttpClientFactory`, exercised by SDK tests; the SDK makes no network calls by itself. |
| Serialization | `kotlinx-serialization` | Compatible with Kotlin 2.4.21 | Format of the exported backup and of `vault.keys`. |

SDK tests:

| Function | Library | Version |
|---|---|---|
| Unit | JUnit 5 + Kotlin test | Latest stable when creating the project |
| Coroutines | `kotlinx-coroutines-test` | 1.11.0 |
| Mocks | MockK | Latest stable |
| Network | `okhttp3:mockwebserver` | 5.4.0 |
| Instrumented (Keystore, SQLCipher) | AndroidX Test + `androidx.test.ext:junit` | Latest stable |
| Argon2id cross-check (instrumented) | `org.bouncycastle:bcprov-jdk18on` | 1.87 (latest on Maven Central, verified 2026-12-09); `androidTestImplementation` only, `checkForbiddenDependencies` fails if it reaches a shipped configuration |
| Local Android | Robolectric | Only for what does not touch the real Keystore |
| Coverage | JaCoCo through AGP | Gradle's default tool version (not pinned); see section 5 |

## 4. App dependencies (`:app`)

| Function | Library | Version | Decision |
|---|---|---|---|
| UI | Jetpack Compose (BOM) | 2026.09.00 (Compose 1.12.1) | With Material 3. Last BOM compatible with compileSdk 37.0: Compose 1.13 (BOM 2026.11.00 and later) requires compileSdk 37.1. Moving to 37.1 is a separate decision. |
| Navigation | Navigation Compose | Latest stable | Screens from Figma. |
| Dependency injection | Hilt (`com.google.dagger:hilt-android`) | 2.61 | Chosen over manual injection because it is the standard expected in a portfolio. 2.61 (stable, 2026-12-02) instead of 2.59.2: 2.59.2 bundles kotlin-metadata-jvm 2.2.20, which cannot read Kotlin 2.4 metadata; 2.61 bundles 2.3.21 and builds with Kotlin 2.4.21 and AGP 9.5.1 (verified by build). The Hilt plugin requires AGP 9.0+. |
| Hilt + Compose | `androidx.hilt:hilt-navigation-compose` | 1.4.0 | |
| Lifecycle | `androidx.lifecycle` (viewmodel-compose, runtime-compose) | 2.11.1 | Plus `activity-compose` 1.13.0. |
| Annotation processor | KSP for Hilt | See section 2 | No KAPT. |
| UI tests | Compose UI test + Hilt testing | Latest stable | |

App rules:

- Depends on `:vault-sdk` only through its public API.
- Declares no cryptographic, database or network dependencies of its own. If a screen needs something like that, it is missing from the SDK.
- All windows with secrets use `FLAG_SECURE`, applied by the app based on what the SDK indicates.

## 5. Repository quality and security

| Tool | Version | Use |
|---|---|---|
| Android Lint | Included in AGP | `warningsAsErrors = true` in `:vault-sdk`. The checks `AndroidGradlePluginVersion`, `GradleDependency` and `NewerVersionAvailable` are disabled: they query remote repositories and would fail the build whenever a newer release appears, contradicting the deliberately pinned versions; Dependabot proposes updates instead. |
| detekt | 2.0.0-alpha.7 (plugin `dev.detekt`) | Replaces alpha.4: alpha.4 was built against AGP 9.2.1; alpha.7 is built against KGP 2.4.21 and AGP 9.5.3. Used alone, without Spotless/ktlint. Shared config `config/detekt/detekt.yml` (with `ForbiddenImport` of `com.kyuri.vault.internal.*`); `:vault-sdk` layers `detekt-sdk.yml` on top to switch that rule off for its own internals. CI and `verifyLocal` run the type-resolution tasks `detektMain` and `detektTest` (see "detekt rules" below). It is alpha, so it is accepted as a development tool risk, not a production one. If it causes problems, it is replaced by ktlint via Spotless. |
| ktlint (via Spotless) | — | Not used: detekt covers formatting. Fallback only if detekt 2 alpha breaks. |
| ABI validation (built into the Kotlin Gradle plugin) | KGP 2.4.21 | `abiValidation()` in `:vault-sdk`. Tasks `checkKotlinAbi` (part of `check`) and `updateKotlinAbi`. Versioned dump `vault-sdk/api/vault-sdk.api` (JVM signature format); CI fails if the public API changes without updating it. Requires built-in Kotlin to be opted out (decision D7). |
| `explicitApi()` | Strict | In `:vault-sdk`. |
| JaCoCo | Gradle's default tool version (not pinned) | Coverage gate of `:vault-sdk` (RNF-15). `enableUnitTestCoverage` and `enableAndroidTestCoverage` on the debug build type; the `kyuri.coverage` convention registers `vaultSdkCoverageReport`, which merges the unit `.exec` and connected `.ec` data, and `vaultSdkCoverageVerification`, a `LINE` `COVEREDRATIO` minimum of 0.80 whose only exclusions are generated classes (`R`, `BuildConfig`, `*$WhenMappings`). The task runs no tests and fails if the instrumented data is missing, so it never passes on unit coverage alone. Measured when the gate was added: 96.07 % on API 30. Kover was rejected because it does not merge Android instrumented coverage, and the code that needs the Keystore, argon2kt or SQLCipher can only be covered on a device. |
| R8 | Included in AGP | `:app` release is minified and shrunk (`isMinifyEnabled`, `isShrinkResources`), unsigned until change 5. `:vault-sdk` ships `consumer-rules.pro` (argon2kt and SQLCipher JNI keeps, deliberately duplicating the libraries' own rules, and `-assumenosideeffects` for `android.util.Log`); `:app` has no SDK rules. `:vault-sdk-r8test` proves the consumer rules (section 7). |
| gitleaks | 8.30.1 | In CI (official binary, checksum verified) and as a pre-commit hook. |
| Dependabot | — | Gradle and GitHub Actions, weekly. |
| Dependency verification | `gradle/verification-metadata.xml` | Hashes of all artifacts. |
| SBOM | CycloneDX Gradle plugin | Generated on every release. |

detekt rules (design D12 of `engineering-standards-alignment`). Several rules need type resolution and are silently skipped by the plain `detekt` task, so CI and `verifyLocal` run `detektMain detektTest`:

- `config/detekt/detekt.yml` (both modules): `coroutines>GlobalCoroutineUsage` and `coroutines>SuspendFunSwallowedCancellation` active; `coroutines>InjectDispatcher` stays active (the internal `VaultDispatchers` provider is the only file allowed to name `Dispatchers.Default`/`IO`, with a file-level `@Suppress` and a comment); `style>ForbiddenMethodCall` active with `kotlinx.coroutines.runBlocking` for production sources only (tests are excluded through the rule's `excludes`), keeping detekt's default entries.
- `config/detekt/detekt-sdk.yml` adds `android.util.Log.v/d/i/w/e/wtf/println`, `kotlin.io.print` and `kotlin.io.println` to the SDK's `ForbiddenMethodCall` list. Each `Log` method is listed explicitly: detekt 2.0.0-alpha.7 does not accept wildcards in `ForbiddenMethodCall` (`android.util.Log.*` did not fire on `Log.d`). The full list is repeated, because a layered config replaces the list.
- The plain `detekt` task is not run. Task 2.3 of `engineering-standards-alignment` showed that `detektMain` also reports the rules that need no type resolution (a `com.kyuri.vault.internal.*` import in `:app` produced `ForbiddenImport`, `WildcardImport` and `MayBeConstant`, the same as plain `detekt`), so CI and `verifyLocal` run only `detektMain detektTest`. Each temporary violation of design D12 (injected dispatcher, `Log`, `println`, `GlobalScope`, `runBlocking`, `runCatching` around a suspend call) failed `detektMain`; the same calls under `src/test` did not fail `detektTest`.

CI (GitHub Actions):

1. `build`: `assembleDebug assembleRelease`; compiles `:vault-sdk` and `:app` and builds the minified, unsigned `:app` release.
2. `test`: unit tests.
3. `lint`: Android Lint, detekt with type resolution (`detektMain`, `detektTest`), `checkForbiddenDependencies`, `checkR8TestRules` (guards `vault-sdk-r8test/r8-test-rules.pro`) and a named step running `checkNoInternetPermission` (fails if the merged app manifest contains `android.permission.INTERNET`).
4. `api-check`: `checkKotlinAbi`.
5. `secrets`: gitleaks.
6. `instrumented`: instrumented tests on an emulator (Keystore, SQLCipher, argon2kt and the minified `:vault-sdk-r8test` APK) with API 30 and API 36.
   - The test step creates a marker file as its first command. If the step fails and the marker does not exist (the emulator failed before any test started), an identical second step runs once. A failure after the marker exists is not retried, so flaky tests stay visible.
   - On API 36 only, after the tests: `:vault-sdk:testDebugUnitTest` and `vaultSdkCoverageVerification` (combined unit and instrumented line coverage of `:vault-sdk` of at least 80 %), and the HTML and XML report is uploaded as the `sdk-coverage-report` artifact with `actions/upload-artifact` v7.0.2, pinned by commit SHA.
   - Local command, with a device attached: `./gradlew :vault-sdk:testDebugUnitTest :vault-sdk:connectedDebugAndroidTest vaultSdkCoverageVerification`. `verifyLocal` stays non-instrumented, so it does not run the gate; it does run `assembleRelease` and `checkR8TestRules`.

## 6. Stack decisions and their reasons

| # | Decision | Chosen | Discarded alternative | Reason |
|---|---|---|---|---|
| D1 | Dependency injection | Hilt | Manual | Industry standard and better for a portfolio. The SDK does not depend on Hilt. |
| D2 | Argon2id library | argon2kt | Bouncy Castle | Native and faster, which allows 64 MiB without excessive latency. Bouncy Castle remains plan B if it fails on some device. |
| D3 | DB encryption | `sqlcipher-android` with Room 2.8.5 | Room 3 | Room 3 requires `SQLiteDriver` and there is no stable official integration with SQLCipher. |
| D4 | Kotlin version | 2.4.21 | 2.5.0 | detekt 2.x does not support 2.5 yet. |
| D5 | Biometrics | `biometric` 1.1.0 | 1.4.0-alpha | Stability. |
| D6 | Where the crypto code lives | `:vault-sdk` | Third-party crypto libraries | Smaller attack surface; only the platform plus Argon2 and SQLCipher. |
| D7 | Kotlin integration with AGP 9 and ABI validation | Opt out of built-in Kotlin (`android.builtInKotlin=false` plus `android.newDsl=false`, which AGP requires to apply the separate plugin) and apply `org.jetbrains.kotlin.android`; both options print deprecation warnings on every build; ABI validation built into KGP (`checkKotlinAbi` / `updateKotlinAbi`) | (a) Keep built-in Kotlin with KGP `abiValidation()`; (b) keep built-in Kotlin with the standalone `binary-compatibility-validator` 0.18.2; (c) own `apiDump`/`apiCheck` tasks on top of `org.jetbrains.kotlin:abi-tools`; (d) postpone the ABI check | Tested on 2026-12-09 with AGP 9.5.1: under built-in Kotlin, (a) registers its tasks but never sees the Android compilation (`checkKotlinAbi` fails with "Cannot query the value of this provider because it has no value available", no dump written), and (b) registers no tasks at all because it waits for the `kotlin-android` plugin. (c) keeps built-in Kotlin but means maintaining custom build code on an experimental API. (d) would leave RNF-12 unenforced. Opting out uses official tooling only. Follow-up: return to built-in Kotlin once KGP ABI validation supports it, and in any case before AGP removes the opt-out (see section 8). |

## 7. Repository structure

```
kyuri-vault/
├── app/                      # Compose UI, ViewModels, navigation
├── vault-sdk/                # Security, data and public API
│   ├── api/vault-sdk.api     # Versioned ABI dump (KGP ABI validation)
│   └── consumer-rules.pro    # Keep rules shipped to consumers (argon2kt and SQLCipher JNI, Log stripping)
├── vault-sdk-r8test/         # Test-only library: minified androidTest APK that proves the consumer rules
├── build-logic/              # Convention plugins
├── gradle/
│   ├── libs.versions.toml
│   └── verification-metadata.xml
├── docs/                     # Markdown documentation
│   ├── product/              # Requirements and user stories
│   └── architecture/         # Database, API, stack, threats
├── .github/workflows/
├── LICENSE                   # MIT
├── README.md
├── SECURITY.md
└── CONTRIBUTING.md
```

The product and architecture documents are versioned in `docs/`, so the documentation travels with the code.

`:vault-sdk-r8test` (change `encryption-and-keys`, design D1) is a test-only Android library with no `main` sources and no public API:
- Its `debug` build type minifies its androidTest (`androidTest { enableMinification = true }`) and sets `isDebuggable = false`, because R8 obfuscates only non-debuggable variants. Minifying the SDK's own androidTest would not work: R8 would treat the SDK as a reference library and ignore its consumer rules.
- It depends on `:vault-sdk` and reaches the internal declarations through Kotlin friend paths (`-Xfriend-paths`) pointed at the SDK's compile jar, an AGP-internal path that fails loudly if AGP moves it.
- Its rules file `r8-test-rules.pro` may only keep test classes and test frameworks (`com.kyuri.vault.r8test.**`, `org.junit.**`, `androidx.test.**`); the `checkR8TestRules` task enforces it.
- The test runs Argon2id, AES-256-GCM and a SQLCipher open on the minified SDK and asserts that an SDK internal class is not found by its source name. A negative control showed that the argon2kt `@Keep` annotations and the `proguard.txt` of the SQLCipher AAR already protect those libraries, so the test proves that no app or test rule is needed; the SDK's own rules stay as deliberate, commented duplicates and the test is the guard if a dependency drops its protection.
- `checkKotlinAbi` is disabled in this module.

## 8. Stack risks

| Risk | Effect | Mitigation |
|---|---|---|
| Newly released versions (Kotlin 2.5.0, Room 3, AGP 9.5) | Incompatibilities between plugins | A conservative step is chosen (Kotlin 2.4.21, Room 2.8.5) and upgrades happen separately. |
| detekt 2.x in alpha | False positives or breakage | It is only a development tool; plan B with ktlint. |
| Native argon2kt | Failure loading the `.so` on some device | Alternative loader documented by the library; plan B with Bouncy Castle behind the same internal interface. |
| sqlcipher-android with Room 2.x | Room 2.x enters maintenance | The DB is isolated in `internal`; migrating to Room 3 does not change the public API. |
| Hilt 2.59+ requires AGP 9 | Couples the app to AGP 9 | It is already the chosen AGP. |
| AGP removes the `android.builtInKotlin=false` or `android.newDsl=false` opt-out (D7) | The build stops configuring on that AGP version; ABI validation must move to built-in Kotlin. Until then both flags print deprecation warnings on every build; they are deliberately not suppressed so the follow-up stays visible | Check every AGP release note for the opt-out's status and KGP release notes for ABI validation under built-in Kotlin; migrate as soon as KGP supports it, and before upgrading to an AGP that drops the opt-out. Dependabot AGP bumps are reviewed with this in mind. |

## 9. Work order for the first day of code

1. Create the `kyuri-vault` repository on GitHub with the MIT license and copy `docs/`.
2. Generate the Gradle project with `:vault-sdk` and `:app`, the version catalog and `build-logic`.
3. Enable `explicitApi()`, lint, detekt, KGP ABI validation and gitleaks.
4. Configure CI with the six jobs of section 5.
5. Leave the first commit green with an empty `KyuriVault.create(...)` that compiles, before implementing security.

## 10. Deferred items

These quality and security items are part of the stack but are not set up yet, because there is nothing for them to act on. Each is assigned to the change where it starts to matter; that change's proposal must include it.

| Item | Requirement | Deferred to | Why then |
|---|---|---|---|
| Dependency verification (`gradle/verification-metadata.xml`) | — (section 5) | Change 4 — entries and screens | Room, SQLCipher, argon2kt and Navigation are in by then, so the dependency set is mostly complete and the hash file stops changing on every change. |
| SBOM (CycloneDX Gradle plugin) | — (section 5) | Change 5 — remaining features and first release | The SBOM is generated per release; there is no release before change 5. |
| Release signing (keystore outside the repo, secrets in CI) | RNF-10 | Change 5 — remaining features and first release | Only needed to publish a signed APK; debug builds suffice until then. |
| Full release smoke test on the minified app | RNF-08 | Change 3: on the minified app, create a vault and unlock it. Change 4: also read an entry | Creation and unlock arrive in change 3 and entries in change 4; before then there is no flow to run on the release build. |

Done earlier than first planned:

| Item | Requirement | Done in | Notes |
|---|---|---|---|
| Coverage gate (≥ 80 % of SDK lines, JaCoCo) | RNF-15 | Change `encryption-and-keys` (was change 2 — encryption and keys) | Done. Section 5 describes the tool and the CI job. |
| R8 (`isMinifyEnabled` and `isShrinkResources` in `:app` release), `consumer-rules.pro` in `:vault-sdk` with the argon2kt and SQLCipher JNI keep rules, `-assumenosideeffects` stripping of `android.util.Log`, CI `assembleRelease`, and the minified `:vault-sdk-r8test` instrumented test of Argon2id, AES-GCM and the SQLCipher open | RNF-08 | Change `encryption-and-keys` (was change 5) | Done. Argon2id and SQLCipher arrive in this change, and missing JNI keep rules only show up on a minified build, so the first native code is tested on release from the start. The `r8-analyzer` skill is installed. The full smoke test above stays deferred. |
