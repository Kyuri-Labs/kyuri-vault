## ADDED Requirements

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

## MODIFIED Requirements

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

### Requirement: Single local verification command
Contributors SHALL be able to run every non-instrumented check of the CI with a single documented Gradle invocation, including detekt with type resolution. (RNF-16; review H28)

#### Scenario: Local check
- **WHEN** a contributor runs the documented command on a clean checkout
- **THEN** build, unit tests, Android Lint, detekt with type resolution and the API check run and report the same result as CI
