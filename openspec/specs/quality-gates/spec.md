# quality-gates Specification

## Purpose
Defines the automated checks every change must pass, locally and on GitHub Actions, before it can be merged or archived: build, tests, lint, static analysis, API check and secret scanning.

## Requirements

### Requirement: CI on every pull request
GitHub Actions SHALL run six jobs on every pull request and every push to `main`: `build`, `test`, `lint`, `api-check`, `secrets` and `instrumented`; a failure in any job SHALL fail the run. (RNF-16)

#### Scenario: All jobs green
- **WHEN** a pull request builds, passes tests, lint, detekt, the API check and the secret scan
- **THEN** all six jobs succeed

#### Scenario: One job fails
- **WHEN** any of the six jobs fails
- **THEN** the workflow run is reported as failed on the pull request

### Requirement: Unit tests
The `test` job SHALL run the JVM unit tests of both modules and fail if any test fails. (RNF-15, RNF-16)

#### Scenario: Failing unit test
- **WHEN** a unit test fails
- **THEN** the `test` job fails

### Requirement: Instrumented tests on the minimum and a recent API level
The `instrumented` job SHALL run the instrumented tests on emulators with API 30 and API 36. (RNF-15, RNF-20)

#### Scenario: Failure on one API level
- **WHEN** an instrumented test fails only on API 30
- **THEN** the `instrumented` job fails

### Requirement: Lint and static analysis
The `lint` job SHALL run Android Lint, with warnings treated as errors in `:vault-sdk`. It SHALL also run detekt on both modules with type resolution for production and test sources, so that rules needing type information are applied. Any reported issue not in a committed baseline SHALL fail the job. (RNF-16; review H28)

#### Scenario: Lint warning in the SDK
- **WHEN** Android Lint reports a warning in `:vault-sdk`
- **THEN** the `lint` job fails

#### Scenario: detekt finding
- **WHEN** detekt reports a new finding
- **THEN** the `lint` job fails

#### Scenario: Rule needing type resolution
- **WHEN** a rule that needs type information, such as the injected-dispatcher rule, finds an issue
- **THEN** the `lint` job reports it and fails

### Requirement: Network permission gate
CI SHALL run a dedicated check that fails when the merged manifest of any app build variant contains `android.permission.INTERNET`. (RNF-07)

#### Scenario: INTERNET permission introduced
- **WHEN** a pull request adds `android.permission.INTERNET` to the app's merged manifest, directly or through a dependency
- **THEN** the CI run fails with a message naming the permission

#### Scenario: Test-only manifests
- **WHEN** only an instrumented-test APK manifest contains the permission
- **THEN** the check does not fail, because test APKs are not shipped

### Requirement: Public API check
The `api-check` job SHALL compare the SDK public API with the committed API dump and fail on any difference. (RNF-12)

#### Scenario: API dump out of date
- **WHEN** a pull request changes the public API without updating the dump
- **THEN** the `api-check` job fails

### Requirement: Secret scanning
The `secrets` job SHALL scan the full git history of the pull request with gitleaks and fail on any finding; the repository SHALL also provide a pre-commit hook that runs the same scan on staged changes. (RNF-10)

#### Scenario: Secret committed
- **WHEN** a commit adds something that matches a secret pattern, such as a private key
- **THEN** the `secrets` job fails

#### Scenario: Local hook
- **WHEN** a contributor with the hook enabled tries to commit a staged secret
- **THEN** the commit is rejected

### Requirement: Single local verification command
Contributors SHALL be able to run every non-instrumented check of the CI with a single documented Gradle invocation, including detekt with type resolution. (RNF-16; review H28)

#### Scenario: Local check
- **WHEN** a contributor runs the documented command on a clean checkout
- **THEN** build, unit tests, Android Lint, detekt with type resolution and the API check run and report the same result as CI

### Requirement: Automated dependency updates
Dependabot SHALL propose weekly updates for Gradle dependencies and GitHub Actions. (RNF-16)

#### Scenario: New version available
- **WHEN** a newer version of a catalog dependency or a workflow action is published
- **THEN** Dependabot opens a pull request within a week

### Requirement: Engineering rules enforced by static analysis
The detekt configuration SHALL reject:
- hard-coded coroutine dispatchers outside the SDK's dispatcher provider;
- `GlobalScope`;
- `suspend` code that swallows cancellation;
- logging calls, `print`/`println` and `runBlocking` in SDK production code;
- `runBlocking` in app production code.

These rules SHALL run in the `lint` job and in the local verification command. (RNF-08, RNF-16; review H28)

#### Scenario: Hard-coded dispatcher
- **WHEN** SDK production code uses `Dispatchers.IO` directly instead of the injected dispatcher
- **THEN** the `lint` job fails

#### Scenario: Logging in the SDK
- **WHEN** SDK production code calls `android.util.Log` or `println`
- **THEN** the `lint` job fails

#### Scenario: Global scope
- **WHEN** code in either module launches a coroutine in `GlobalScope`
- **THEN** the `lint` job fails

#### Scenario: Swallowed cancellation
- **WHEN** a `suspend` function catches every exception around a suspending call without rethrowing cancellation
- **THEN** the `lint` job fails

#### Scenario: Blocking in production code
- **WHEN** production code in either module calls `runBlocking`
- **THEN** the `lint` job fails
