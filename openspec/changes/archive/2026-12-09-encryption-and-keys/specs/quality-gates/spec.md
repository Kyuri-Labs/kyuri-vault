## MODIFIED Requirements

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

## ADDED Requirements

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
