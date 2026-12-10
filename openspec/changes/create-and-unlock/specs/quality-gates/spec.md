## ADDED Requirements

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
