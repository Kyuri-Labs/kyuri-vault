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
The `instrumented` job SHALL run the instrumented tests on emulators with API 30 and API 36. When the emulator fails before any test starts, the job SHALL retry once; a test failure SHALL NOT be retried. (RNF-15, RNF-20)

#### Scenario: Failure on one API level
- **WHEN** an instrumented test fails only on API 30
- **THEN** the `instrumented` job fails

#### Scenario: Emulator fails to start
- **WHEN** the emulator fails before any test starts on the first attempt and starts on the second
- **THEN** the job runs the tests on the second attempt and reports their result

#### Scenario: Emulator fails twice
- **WHEN** the emulator fails before any test starts on both attempts
- **THEN** the job fails

#### Scenario: Test failure is not retried
- **WHEN** a test fails after the tests started
- **THEN** the job fails without a second attempt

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

### Requirement: Minified release build
The `:app` release build SHALL be shrunk and obfuscated with R8, and the `build` job SHALL build it on every pull request. `:vault-sdk` SHALL ship the keep rules its own code and its native libraries need as consumer rules, so an app that depends on the SDK needs no SDK-specific rules of its own. Release builds SHALL strip `android.util.Log` calls. (RNF-08, RNF-16)

#### Scenario: Release build in CI
- **WHEN** a pull request is opened
- **THEN** the `build` job builds the minified `:app` release variant and fails if R8 fails

#### Scenario: App declares no SDK rules
- **WHEN** the `:app` ProGuard files are inspected
- **THEN** they contain no rule that names an SDK, argon2kt or SQLCipher class

#### Scenario: Logs stripped
- **WHEN** the SDK consumer rules are inspected
- **THEN** they declare the `android.util.Log` methods free of side effects, so R8 removes their calls from release builds

### Requirement: Consumer rules proven on minified code
An instrumented test SHALL run on SDK code minified by R8 with only the consumer rules that travel inside the AARs (the SDK's `consumer-rules.pro` and the rules its dependencies ship), and SHALL execute Argon2id, AES-GCM and the opening of an encrypted database, native calls included. The test build MAY add keep rules only for test classes; it MUST NOT keep any SDK, argon2kt or SQLCipher class. The test SHALL run in the `instrumented` job on both API levels. (RNF-08, RNF-15)

#### Scenario: Native code survives R8
- **WHEN** the minified test runs Argon2id, AES-GCM and the database open
- **THEN** each operation succeeds and its output matches the expected value

#### Scenario: Code really minified
- **WHEN** the minified test looks up an SDK internal class by its source name
- **THEN** the class is not found, which shows the SDK code under test was shrunk and obfuscated

#### Scenario: Test rules inspected
- **WHEN** the keep rules of the minified test build are inspected
- **THEN** every rule targets only test classes

### Requirement: SDK coverage gate
CI SHALL measure line coverage of `:vault-sdk` production code from its unit and instrumented tests combined, and SHALL fail the run when it is below 80 %. Generated code MAY be excluded; hand-written SDK code MUST NOT be. (RNF-15, RNF-16)

#### Scenario: Coverage below the gate
- **WHEN** combined SDK line coverage is 79 %
- **THEN** the coverage check fails and the workflow run fails

#### Scenario: Coverage at the gate
- **WHEN** combined SDK line coverage is exactly 80 %
- **THEN** the coverage check passes

#### Scenario: Local check
- **WHEN** a contributor runs the documented coverage command with an emulator or device connected
- **THEN** it computes the same combined coverage and gives the same pass or fail as CI

### Requirement: Release smoke test on the minified app
An instrumented test SHALL drive the real UI of the minified app, built with only the shipped rules plus the listed exceptions, through UiAutomator and language-independent locators. It SHALL create a vault, lock it, enter a wrong PIN, check the attempts left and unlock. It SHALL run in the `instrumented` job on both API levels; later changes extend it. (RNF-08, HU-01, HU-04, HU-05)

#### Scenario: UI driver shares no runtime with the app
- **WHEN** the smoke test dependencies are inspected
- **THEN** it uses UiAutomator, not compose-ui-test, and finds elements by test tags exposed as resource ids in `qa` only, never by device-language text

#### Scenario: Full flow on minified code
- **WHEN** the smoke test runs on the minified app
- **THEN** creation, lock, the wrong-PIN feedback and unlock all succeed through the UI

#### Scenario: Code really minified
- **WHEN** the smoke test looks up an SDK internal class by its source name in the app under test
- **THEN** the class is not found

### Requirement: Keep rule exceptions for the minified test build
No extra keep rule SHALL target the code under test (app, SDK, argon2kt, SQLCipher). The only exceptions SHALL be listed runtime libraries that the test framework shares with the app, each with its reason and one rule for exactly that package, in a rules file used only by `qa`. (RNF-08)

#### Scenario: Current exception list
- **WHEN** the `qa`-only rules file is read
- **THEN** it keeps exactly `androidx.tracing` (loaded by `androidx.test.runner` at startup) and `kotlin` (`kotlin.LazyKt`, needed by `androidx.test` at startup)

#### Scenario: Test keep rules inspected
- **WHEN** the keep rules of the minified test build are inspected
- **THEN** every rule targets only test classes, test frameworks or a listed shared runtime library

#### Scenario: Unlisted rule in the qa rules file
- **WHEN** the `qa`-only rules file holds a rule for a package that is not on the list, a wildcard broader than the listed package, or misses or repeats a listed rule
- **THEN** `checkR8TestRules` fails

#### Scenario: Release unchanged
- **WHEN** the release build is configured
- **THEN** it does not use the `qa`-only rules file

### Requirement: Crashed instrumented runs fail
Every instrumented run of every module, normal or minified, SHALL fail unless its JUnit XML results show at least one executed test and no failure or error. A run where the test process crashes before the first test, which AGP reports with exit code 0, SHALL therefore fail locally and in CI. Results of an earlier run SHALL never be read as the current run's. (RNF-08; found in task 4.1)

#### Scenario: Crash before the first test
- **WHEN** the instrumentation process crashes at startup and the connected task exits with code 0
- **THEN** the results check fails the build

#### Scenario: Crash during the run
- **WHEN** the process crashes after some tests have run
- **THEN** the build fails

#### Scenario: Nothing executed
- **WHEN** every test of the run was skipped or no results were written
- **THEN** the results check fails the build

#### Scenario: Device dropped during the run
- **WHEN** the run uses several devices and one goes offline, leaving an empty results file while the task succeeds
- **THEN** the results check fails the build, even if the other devices executed tests

#### Scenario: Stale results
- **WHEN** a previous run left passing results and the current run writes none
- **THEN** the results check fails the build

### Requirement: UI tests of the screens
Every screen SHALL have Compose UI tests for its states and its error cases, using fake state and lambdas, never a real vault. Every icon button SHALL be checked to have a content description and every touch target to be at least 48 dp. (RNF-21, RNF-23)

#### Scenario: Screen states covered
- **WHEN** the UI tests of a screen run
- **THEN** each state of that screen and each error message is rendered and asserted at least once

#### Scenario: Accessibility checks
- **WHEN** the UI tests run
- **THEN** a missing content description or a touch target smaller than 48 dp fails the test
