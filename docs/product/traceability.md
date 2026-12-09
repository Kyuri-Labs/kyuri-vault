# Traceability — Kyuri Vault OSS

Maps every requirement (RF, RNF) and user story (HU) to the OpenSpec spec requirement that covers it. The specs in [`openspec/specs/`](../../openspec/specs/) are normative; see [Requirements](oss-requirements.md) and [User stories](oss-user-stories.md) for context.

Spec references use `capability › Requirement name`. The `sdk-boundary` and `quality-gates` capabilities come from the archived change [`2026-12-09-project-foundation`](../../openspec/changes/archive/2026-12-09-project-foundation/). The capability `sdk-concurrency` and the requirements marked in the last section come from the change `engineering-standards-alignment`.

**Gap** means no spec requirement covers it yet; the column says what is missing and where it should go.

## Functional requirements (RF)

| ID | Spec requirement(s) |
|---|---|
| RF-01 | pin-and-unlock › Vault creation with a PIN; pin-and-unlock › Trivial PIN rejection; pin-and-unlock › Vault state machine; pin-and-unlock › Operations in the wrong state |
| RF-02 | pin-and-unlock › Biometric unlock |
| RF-03 | pin-and-unlock › Unlock with PIN; pin-and-unlock › Biometric unlock; pin-and-unlock › Vault state machine; pin-and-unlock › Operations in the wrong state |
| RF-03a | pin-and-unlock › Own keypad with shuffled layout |
| RF-03b | pin-and-unlock › Own keypad with shuffled layout |
| RF-04 | pin-and-unlock › Staggered lockout after failed attempts; pin-and-unlock › Durable key file; pin-and-unlock › Lockout robust to reboots and time changes; secrets-and-clipboard › Failed re-authentication outcomes; sdk-concurrency › Serialized PIN verification; sdk-concurrency › Monotonic timing |
| RF-05 | pin-and-unlock › Automatic and manual lock; pin-and-unlock › Vault state machine; pin-and-unlock › Operations in the wrong state; pin-and-unlock › Interaction tracking; security-settings › Configurable timeouts; secrets-and-clipboard › Clipboard clearing on lock; sdk-concurrency › Lock during an operation; sdk-concurrency › Monotonic timing |
| RF-06 | pin-and-unlock › Automatic and manual lock; pin-and-unlock › Lock check on return from background; sdk-concurrency › Lock during an operation |
| RF-07 | pin-and-unlock › Invalidated biometrics |
| RF-08 | entries › Entry creation |
| RF-09 | entries › Field validation |
| RF-10 | entries › Vault list (also while locked) |
| RF-11 | entries › Search and filter |
| RF-12 | entries › Search and filter |
| RF-13 | entries › Entry detail |
| RF-14 | entries › Entry editing; secrets-and-clipboard › Single-use re-authentication tokens |
| RF-15 | secrets-and-clipboard › Reveal a secret; secrets-and-clipboard › Single-use re-authentication tokens; sdk-concurrency › Monotonic timing |
| RF-16 | secrets-and-clipboard › Secure copy to clipboard; secrets-and-clipboard › Single-use re-authentication tokens; secrets-and-clipboard › Clipboard clearing on lock; secrets-and-clipboard › Clipboard clearing without focus; secrets-and-clipboard › Pending clipboard clearing after process death; security-settings › Configurable timeouts; sdk-concurrency › Monotonic timing |
| RF-17 | entries › Entry deletion |
| RF-18 | entries › Password strength indicator; password-generator › Strength estimation |
| RF-19 | password-generator › Random passwords; password-generator › Use of the generated value |
| RF-19a | password-generator › Use of the generated value |
| RF-20 | password-generator › Random passwords |
| RF-21 | password-generator › Passphrases |
| RF-22 | security-settings › Real security status |
| RF-23 | security-settings › PIN change; pin-and-unlock › Durable key file |
| RF-24 | security-settings › Biometrics toggle |
| RF-25 | backup-and-wipe › Encrypted export; backup-and-wipe › Interrupted export leaves nothing; sdk-concurrency › One key derivation at a time |
| RF-26 | backup-and-wipe › Verified import; pin-and-unlock › Unrecoverable vault; pin-and-unlock › Reset of an unrecoverable vault; sdk-concurrency › One key derivation at a time |
| RF-27 | backup-and-wipe › Full vault wipe; pin-and-unlock › Vault state machine; pin-and-unlock › Unrecoverable vault; pin-and-unlock › Reset of an unrecoverable vault |
| RF-28 | pin-and-unlock › Optional wipe after 10 failures; pin-and-unlock › Vault state machine; secrets-and-clipboard › Failed re-authentication outcomes; security-settings › Wipe-after-failures option |

## Non-functional requirements (RNF)

| ID | Spec requirement(s) |
|---|---|
| RNF-01 | entries › Entry creation |
| RNF-02 | pin-and-unlock › Vault creation with a PIN; pin-and-unlock › Unlock with PIN; pin-and-unlock › The PIN is never exposed as text; pin-and-unlock › Durable key file; sdk-concurrency › Serialized PIN verification; sdk-concurrency › One key derivation at a time |
| RNF-03 | pin-and-unlock › Biometric unlock |
| RNF-04 | pin-and-unlock › The PIN is never exposed as text; pin-and-unlock › Automatic and manual lock; secrets-and-clipboard › Reveal a secret; secrets-and-clipboard › Sensitive values in memory; secrets-and-clipboard › Ownership of secret arguments; secrets-and-clipboard › Secret value lifecycle; secrets-and-clipboard › Typed secrets in text fields; sdk-concurrency › Cancellation; sdk-concurrency › Lock during an operation |
| RNF-05 | secrets-and-clipboard › Screen and keyboard protection; sdk-boundary › Screen capture blocked |
| RNF-06 | backup-and-wipe › Only backup channel; sdk-boundary › No system backup |
| RNF-07 | security-settings › SSL pinning demonstration; sdk-boundary › No network permission; quality-gates › Network permission gate |
| RNF-08 | pin-and-unlock › The PIN is never exposed as text; secrets-and-clipboard › Sensitive values in memory; quality-gates › Engineering rules enforced by static analysis (no logging in the SDK). **Gap:** "release builds strip debug logs with R8" has no requirement; deferred to change 2 (see `oss-tech-stack.md` section 10) |
| RNF-09 | secrets-and-clipboard › Screen and keyboard protection; secrets-and-clipboard › Typed secrets in text fields |
| RNF-10 | quality-gates › Secret scanning |
| RNF-11 | sdk-concurrency › Main-safe public API; sdk-concurrency › One vault instance per process; sdk-boundary › Two-module split; › Explicit public API; › App has no crypto, database or network dependencies; › App cannot import SDK internals |
| RNF-12 | sdk-boundary › Explicit public API; › Versioned API dump; quality-gates › Public API check; sdk-concurrency › Cancellation. **Gap:** "typed `sealed` results instead of exceptions" has no requirement; belongs in `sdk-boundary` when the first fallible operation is added (change 2) |
| RNF-13 | security-settings › Single security policy; sdk-boundary › No replaceable security dependencies in the public API |
| RNF-14 | security-settings › SSL pinning demonstration (internal capability) |
| RNF-15 | quality-gates › Unit tests; › Instrumented tests on the minimum and a recent API level. **Gap:** the "≥ 80 % line coverage" gate is deferred to change 2 (see `oss-tech-stack.md` section 10) |
| RNF-16 | quality-gates › CI on every pull request and the other `quality-gates` requirements, including quality-gates › Engineering rules enforced by static analysis; › Lint and static analysis; › Single local verification command |
| RNF-17 | entries › Non-destructive migrations |
| RNF-18 | pin-and-unlock › Unlock with PIN; pin-and-unlock › Biometric unlock; pin-and-unlock › Initialization state; sdk-concurrency › Main-safe public API |
| RNF-19 | entries › Vault list |
| RNF-20 | sdk-boundary › Supported platform levels; quality-gates › Instrumented tests on the minimum and a recent API level |
| RNF-21 | secrets-and-clipboard › Screen and keyboard protection (masked secrets announced as "oculto" ("hidden")). **Gap:** 48 dp touch targets, 4.5:1 contrast and TalkBack labels on icon buttons have no requirement; belongs in a UI accessibility capability with the first real screens (change 3) |
| RNF-22 | sdk-boundary › Localized UI resources |
| RNF-23 | pin-and-unlock › Fixed keypad with TalkBack |

## User stories (HU)

| ID | Spec requirement(s) |
|---|---|
| HU-01 | pin-and-unlock › Vault creation with a PIN; › Trivial PIN rejection; › Vault state machine; › Initialization state; sdk-boundary › Initial vault state |
| HU-02 | pin-and-unlock › Biometric unlock |
| HU-03 | pin-and-unlock › Biometric unlock |
| HU-04 | pin-and-unlock › Own keypad with shuffled layout; › Fixed keypad with TalkBack; › Unlock with PIN; › Vault state machine |
| HU-05 | pin-and-unlock › Staggered lockout after failed attempts; › Optional wipe after 10 failures; › Lockout robust to reboots and time changes; secrets-and-clipboard › Failed re-authentication outcomes |
| HU-06 | pin-and-unlock › Automatic and manual lock; › Vault state machine; › Interaction tracking; › Lock check on return from background |
| HU-07 | pin-and-unlock › Invalidated biometrics |
| HU-08 | entries › Entry creation; › Field validation; › Password strength indicator |
| HU-09 | entries › Entry creation; › Field validation |
| HU-10 | entries › Entry creation; › Field validation; › Password strength indicator |
| HU-11 | entries › Entry creation; › Field validation |
| HU-12 | entries › Vault list (also while locked) |
| HU-13 | entries › Search and filter |
| HU-14 | entries › Entry detail |
| HU-15 | entries › Entry editing |
| HU-16 | secrets-and-clipboard › Reveal a secret |
| HU-17 | secrets-and-clipboard › Secure copy to clipboard; › Clipboard clearing on lock; › Clipboard clearing without focus; › Pending clipboard clearing after process death |
| HU-18 | entries › Entry deletion |
| HU-19 | password-generator › all requirements |
| HU-20 | security-settings › Real security status; › Configurable timeouts |
| HU-21 | security-settings › PIN change (atomic under cancellation); › Biometrics toggle; pin-and-unlock › Trivial PIN rejection |
| HU-22 | backup-and-wipe › Encrypted export; › Interrupted export leaves nothing |
| HU-23 | backup-and-wipe › Verified import; pin-and-unlock › Reset of an unrecoverable vault |
| HU-24 | backup-and-wipe › Full vault wipe; pin-and-unlock › Reset of an unrecoverable vault |

## Change `engineering-standards-alignment`

Every requirement added or modified by the change, with the requirements and user stories it covers. Rows marked **new** are added requirements (capability `sdk-concurrency` is new as a whole); the others modify an existing requirement. The RF/RNF/HU come from the tags in the spec deltas; HU entries in parentheses are derived from the RF through the tables above.

| Capability › Requirement | RF | RNF | HU |
|---|---|---|---|
| pin-and-unlock › Vault state machine (new) | RF-01, RF-03, RF-05, RF-27, RF-28 | — | HU-01, HU-04, HU-06 |
| pin-and-unlock › Operations in the wrong state (new) | RF-01, RF-03, RF-05 | — | (HU-01, HU-04, HU-06) |
| pin-and-unlock › Initialization state (new) | — | RNF-18 | HU-01 |
| pin-and-unlock › Unrecoverable vault (new) | RF-26, RF-27 | — | (HU-23, HU-24) |
| pin-and-unlock › Reset of an unrecoverable vault (new) | RF-26, RF-27 | — | HU-23, HU-24 |
| pin-and-unlock › Durable key file (new) | RF-04, RF-23 | RNF-02 | (HU-05, HU-21) |
| pin-and-unlock › Lockout robust to reboots and time changes (new) | RF-04 | — | HU-05 |
| pin-and-unlock › Interaction tracking (new) | RF-05 | — | HU-06 |
| pin-and-unlock › Lock check on return from background (new) | RF-06 | — | HU-06 |
| pin-and-unlock › Vault creation with a PIN | RF-01 | RNF-02 | HU-01 |
| pin-and-unlock › Staggered lockout after failed attempts | RF-04 | — | HU-05 |
| pin-and-unlock › Automatic and manual lock | RF-05, RF-06 | RNF-04 | HU-06 |
| secrets-and-clipboard › Failed re-authentication outcomes (new) | RF-04, RF-28 | — | HU-05 |
| secrets-and-clipboard › Clipboard clearing on lock (new) | RF-05, RF-16 | — | (HU-06, HU-17) |
| secrets-and-clipboard › Clipboard clearing without focus (new) | RF-16 | — | (HU-17) |
| secrets-and-clipboard › Pending clipboard clearing after process death (new) | RF-16 | — | (HU-17) |
| secrets-and-clipboard › Ownership of secret arguments (new) | — | RNF-04 | — |
| secrets-and-clipboard › Secret value lifecycle (new) | — | RNF-04 | (HU-16) |
| secrets-and-clipboard › Typed secrets in text fields (new) | — | RNF-04, RNF-09 | — |
| secrets-and-clipboard › Single-use re-authentication tokens | RF-14, RF-15, RF-16 | — | (HU-15, HU-16, HU-17) |
| secrets-and-clipboard › Secure copy to clipboard | RF-16 | — | HU-17 |
| secrets-and-clipboard › Sensitive values in memory | — | RNF-04, RNF-08 | — |
| entries › Vault list | RF-10 | RNF-19 | HU-12 |
| security-settings › Configurable timeouts | RF-05, RF-16 | — | HU-20 |
| security-settings › PIN change | RF-23 | — | HU-21 |
| security-settings › SSL pinning demonstration | — | RNF-07, RNF-14 | — |
| backup-and-wipe › Interrupted export leaves nothing (new) | RF-25 | — | HU-22 |
| backup-and-wipe › Verified import | RF-26 | — | HU-23 |
| backup-and-wipe › Full vault wipe | RF-27 | — | HU-24 |
| sdk-boundary › No replaceable security dependencies in the public API (new) | — | RNF-13 | — |
| sdk-boundary › Initial vault state | — | — | HU-01 |
| sdk-boundary › App has no crypto, database or network dependencies | — | RNF-11 | — |
| quality-gates › Engineering rules enforced by static analysis (new) | — | RNF-08, RNF-16 | — |
| quality-gates › Lint and static analysis | — | RNF-16 | — |
| quality-gates › Single local verification command | — | RNF-16 | — |
| sdk-concurrency › Main-safe public API (new) | — | RNF-11, RNF-18 | — |
| sdk-concurrency › Serialized PIN verification (new) | RF-04 | RNF-02 | HU-05 |
| sdk-concurrency › One key derivation at a time (new) | RF-25, RF-26 | RNF-02 | (HU-22, HU-23) |
| sdk-concurrency › One vault instance per process (new) | — | RNF-11 | — |
| sdk-concurrency › Cancellation (new) | — | RNF-04, RNF-12 | — |
| sdk-concurrency › Lock during an operation (new) | RF-05, RF-06 | RNF-04 | HU-06 |
| sdk-concurrency › Monotonic timing (new) | RF-04, RF-05, RF-15, RF-16 | — | (HU-05, HU-06, HU-16, HU-17) |
