# Traceability — Kyuri Vault OSS

Maps every requirement (RF, RNF) and user story (HU) to the OpenSpec spec requirement that covers it. The specs in [`openspec/specs/`](../../openspec/specs/) are normative; see [Requirements](oss-requirements.md) and [User stories](oss-user-stories.md) for context.

Spec references use `capability › Requirement name`. Capabilities marked *(pending: project-foundation)* are delta specs of the change [`project-foundation`](../../openspec/changes/project-foundation/) and move to `openspec/specs/` when it is archived.

**Gap** means no spec requirement covers it yet; the column says what is missing and where it should go.

## Functional requirements (RF)

| ID | Spec requirement(s) |
|---|---|
| RF-01 | pin-and-unlock › Vault creation with a PIN; pin-and-unlock › Trivial PIN rejection |
| RF-02 | pin-and-unlock › Biometric unlock |
| RF-03 | pin-and-unlock › Unlock with PIN; pin-and-unlock › Biometric unlock |
| RF-03a | pin-and-unlock › Own keypad with shuffled layout |
| RF-03b | pin-and-unlock › Own keypad with shuffled layout |
| RF-04 | pin-and-unlock › Staggered lockout after failed attempts |
| RF-05 | pin-and-unlock › Automatic and manual lock; security-settings › Configurable timeouts |
| RF-06 | pin-and-unlock › Automatic and manual lock |
| RF-07 | pin-and-unlock › Invalidated biometrics |
| RF-08 | entries › Entry creation |
| RF-09 | entries › Field validation |
| RF-10 | entries › Vault list |
| RF-11 | entries › Search and filter |
| RF-12 | entries › Search and filter |
| RF-13 | entries › Entry detail |
| RF-14 | entries › Entry editing; secrets-and-clipboard › Single-use re-authentication tokens |
| RF-15 | secrets-and-clipboard › Reveal a secret; secrets-and-clipboard › Single-use re-authentication tokens |
| RF-16 | secrets-and-clipboard › Secure copy to clipboard; security-settings › Configurable timeouts |
| RF-17 | entries › Entry deletion |
| RF-18 | entries › Password strength indicator; password-generator › Strength estimation |
| RF-19 | password-generator › Random passwords; password-generator › Use of the generated value |
| RF-19a | password-generator › Use of the generated value |
| RF-20 | password-generator › Random passwords |
| RF-21 | password-generator › Passphrases |
| RF-22 | security-settings › Real security status |
| RF-23 | security-settings › PIN change |
| RF-24 | security-settings › Biometrics toggle |
| RF-25 | backup-and-wipe › Encrypted export |
| RF-26 | backup-and-wipe › Verified import |
| RF-27 | backup-and-wipe › Full vault wipe |
| RF-28 | pin-and-unlock › Optional wipe after 10 failures; security-settings › Wipe-after-failures option |

## Non-functional requirements (RNF)

| ID | Spec requirement(s) |
|---|---|
| RNF-01 | entries › Entry creation |
| RNF-02 | pin-and-unlock › Vault creation with a PIN; pin-and-unlock › Unlock with PIN; pin-and-unlock › The PIN is never exposed as text |
| RNF-03 | pin-and-unlock › Biometric unlock |
| RNF-04 | pin-and-unlock › The PIN is never exposed as text; pin-and-unlock › Automatic and manual lock; secrets-and-clipboard › Reveal a secret; secrets-and-clipboard › Sensitive values in memory |
| RNF-05 | secrets-and-clipboard › Screen and keyboard protection; sdk-boundary › Screen capture blocked *(pending: project-foundation)* |
| RNF-06 | backup-and-wipe › Only backup channel; sdk-boundary › No system backup *(pending: project-foundation)* |
| RNF-07 | security-settings › SSL pinning demonstration; sdk-boundary › No network permission *(pending)*; quality-gates › Network permission gate *(pending)* |
| RNF-08 | pin-and-unlock › The PIN is never exposed as text; secrets-and-clipboard › Sensitive values in memory. **Gap:** "release builds strip debug logs with R8" has no requirement; deferred to change 5 (see `oss-tech-stack.md` section 10) |
| RNF-09 | secrets-and-clipboard › Screen and keyboard protection |
| RNF-10 | quality-gates › Secret scanning *(pending: project-foundation)* |
| RNF-11 | sdk-boundary › Two-module split; › Explicit public API; › App has no crypto, database or network dependencies; › App cannot import SDK internals *(pending: project-foundation)* |
| RNF-12 | sdk-boundary › Explicit public API; › Versioned API dump; quality-gates › Public API check *(pending)*. **Gap:** "typed `sealed` results instead of exceptions" has no requirement; belongs in `sdk-boundary` when the first fallible operation is added (change 2) |
| RNF-13 | security-settings › Single security policy |
| RNF-14 | security-settings › SSL pinning demonstration |
| RNF-15 | quality-gates › Unit tests; › Instrumented tests on the minimum and a recent API level *(pending)*. **Gap:** the "≥ 80 % line coverage" gate is deferred to change 2 (see `oss-tech-stack.md` section 10) |
| RNF-16 | quality-gates › CI on every pull request and the other `quality-gates` requirements *(pending: project-foundation)* |
| RNF-17 | entries › Non-destructive migrations |
| RNF-18 | pin-and-unlock › Unlock with PIN; pin-and-unlock › Biometric unlock |
| RNF-19 | entries › Vault list |
| RNF-20 | sdk-boundary › Supported platform levels; quality-gates › Instrumented tests on the minimum and a recent API level *(pending: project-foundation)* |
| RNF-21 | secrets-and-clipboard › Screen and keyboard protection (masked secrets announced as "oculto" ("hidden")). **Gap:** 48 dp touch targets, 4.5:1 contrast and TalkBack labels on icon buttons have no requirement; belongs in a UI accessibility capability with the first real screens (change 3) |
| RNF-22 | sdk-boundary › Localized UI resources *(pending: project-foundation)* |
| RNF-23 | pin-and-unlock › Fixed keypad with TalkBack |

## User stories (HU)

| ID | Spec requirement(s) |
|---|---|
| HU-01 | pin-and-unlock › Vault creation with a PIN; › Trivial PIN rejection; sdk-boundary › Initial vault state *(pending)* |
| HU-02 | pin-and-unlock › Biometric unlock |
| HU-03 | pin-and-unlock › Biometric unlock |
| HU-04 | pin-and-unlock › Own keypad with shuffled layout; › Fixed keypad with TalkBack; › Unlock with PIN |
| HU-05 | pin-and-unlock › Staggered lockout after failed attempts; › Optional wipe after 10 failures |
| HU-06 | pin-and-unlock › Automatic and manual lock |
| HU-07 | pin-and-unlock › Invalidated biometrics |
| HU-08 | entries › Entry creation; › Field validation; › Password strength indicator |
| HU-09 | entries › Entry creation; › Field validation |
| HU-10 | entries › Entry creation; › Field validation; › Password strength indicator |
| HU-11 | entries › Entry creation; › Field validation |
| HU-12 | entries › Vault list |
| HU-13 | entries › Search and filter |
| HU-14 | entries › Entry detail |
| HU-15 | entries › Entry editing |
| HU-16 | secrets-and-clipboard › Reveal a secret |
| HU-17 | secrets-and-clipboard › Secure copy to clipboard |
| HU-18 | entries › Entry deletion |
| HU-19 | password-generator › all requirements |
| HU-20 | security-settings › Real security status; › Configurable timeouts |
| HU-21 | security-settings › PIN change; › Biometrics toggle; pin-and-unlock › Trivial PIN rejection |
| HU-22 | backup-and-wipe › Encrypted export |
| HU-23 | backup-and-wipe › Verified import |
| HU-24 | backup-and-wipe › Full vault wipe |
