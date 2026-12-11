# Traceability — Kyuri Vault OSS

Maps every requirement (RF, RNF) and user story (HU) to the OpenSpec spec requirement that covers it. The specs in [`openspec/specs/`](../../openspec/specs/) are normative; see [Requirements](oss-requirements.md) and [User stories](oss-user-stories.md) for context.

Spec references use `capability › Requirement name`. The `sdk-boundary` and `quality-gates` capabilities come from the archived change [`2026-12-09-project-foundation`](../../openspec/changes/archive/2026-12-09-project-foundation/). The capability `sdk-concurrency` and the requirements marked in the second-to-last section come from the change `engineering-standards-alignment`. The capability `vault-crypto` and the requirements of the `encryption-and-keys` section come from that change. The two last sections cover the changes `create-and-unlock` and `entries-core`.

**Gap** means no spec requirement covers it yet; the column says what is missing and where it should go.

## Functional requirements (RF)

| ID | Spec requirement(s) |
|---|---|
| RF-01 | vault-crypto › Device-bound secret; vault-crypto › Vault Key wrapping; pin-and-unlock › Vault creation with a PIN; pin-and-unlock › Trivial PIN rejection; pin-and-unlock › Vault state machine; pin-and-unlock › Operations in the wrong state; pin-and-unlock › Screen driven by the vault state; pin-and-unlock › PIN screen flow |
| RF-02 | pin-and-unlock › Biometric unlock |
| RF-03 | pin-and-unlock › Unlock with PIN; pin-and-unlock › Biometric unlock; pin-and-unlock › Vault state machine; pin-and-unlock › Operations in the wrong state; pin-and-unlock › Screen driven by the vault state |
| RF-03a | pin-and-unlock › Own keypad with shuffled layout; pin-and-unlock › PIN screen flow |
| RF-03b | pin-and-unlock › Own keypad with shuffled layout |
| RF-04 | pin-and-unlock › Staggered lockout after failed attempts; pin-and-unlock › Durable key file; pin-and-unlock › Lockout robust to reboots and time changes; secrets-and-clipboard › Failed re-authentication outcomes; sdk-concurrency › Serialized PIN verification; sdk-concurrency › Monotonic timing; security-settings › Attempt and timing limits in the policy; pin-and-unlock › Attempt counted before verification; pin-and-unlock › Lockout countdown screen; vault-crypto › Attempts integrity key |
| RF-05 | pin-and-unlock › Automatic and manual lock; pin-and-unlock › Vault state machine; pin-and-unlock › Operations in the wrong state; pin-and-unlock › Interaction tracking; security-settings › Configurable timeouts; secrets-and-clipboard › Clipboard clearing on lock; sdk-concurrency › Lock during an operation; sdk-concurrency › Monotonic timing; pin-and-unlock › Screen driven by the vault state; entries › Database tied to the unlocked session; entries › Database closed on lock; entries › Forms discarded on lock |
| RF-06 | pin-and-unlock › Automatic and manual lock; pin-and-unlock › Lock check on return from background; sdk-concurrency › Lock during an operation; entries › Database closed on lock |
| RF-07 | pin-and-unlock › Invalidated biometrics |
| RF-08 | entries › Entry creation; entries › Database tied to the unlocked session; entries › Storage failures; entries › Register screens |
| RF-09 | entries › Field validation; entries › Text encoding; entries › Card expiry year; entries › Register screens |
| RF-10 | entries › Vault list (also while locked); entries › List read failures; entries › Vault screen |
| RF-11 | entries › Search and filter; entries › Vault screen |
| RF-12 | entries › Search and filter; entries › Vault screen |
| RF-13 | entries › Entry detail; entries › Detail screen |
| RF-14 | entries › Entry editing; secrets-and-clipboard › Single-use re-authentication tokens; entries › Forms discarded on lock |
| RF-15 | secrets-and-clipboard › Reveal a secret; secrets-and-clipboard › Single-use re-authentication tokens; sdk-concurrency › Monotonic timing; security-settings › Attempt and timing limits in the policy |
| RF-16 | secrets-and-clipboard › Secure copy to clipboard; secrets-and-clipboard › Single-use re-authentication tokens; secrets-and-clipboard › Clipboard clearing on lock; secrets-and-clipboard › Clipboard clearing without focus; secrets-and-clipboard › Pending clipboard clearing after process death; security-settings › Configurable timeouts; sdk-concurrency › Monotonic timing |
| RF-17 | entries › Entry deletion; entries › Storage failures; entries › Detail screen |
| RF-18 | entries › Password strength indicator; password-generator › Strength estimation |
| RF-19 | password-generator › Random passwords; password-generator › Use of the generated value |
| RF-19a | password-generator › Use of the generated value |
| RF-20 | password-generator › Random passwords |
| RF-21 | password-generator › Passphrases |
| RF-22 | security-settings › Real security status |
| RF-23 | security-settings › PIN change; pin-and-unlock › Durable key file; pin-and-unlock › Robust key file parsing |
| RF-24 | security-settings › Biometrics toggle |
| RF-25 | backup-and-wipe › Encrypted export; backup-and-wipe › Interrupted export leaves nothing; sdk-concurrency › One key derivation at a time; security-settings › Key derivation limits in the policy |
| RF-26 | backup-and-wipe › Verified import; pin-and-unlock › Unrecoverable vault; pin-and-unlock › Reset of an unrecoverable vault; sdk-concurrency › One key derivation at a time; pin-and-unlock › Unrecoverable screen |
| RF-27 | backup-and-wipe › Full vault wipe; pin-and-unlock › Vault state machine; pin-and-unlock › Unrecoverable vault; pin-and-unlock › Reset of an unrecoverable vault; pin-and-unlock › Unrecoverable screen |
| RF-28 | pin-and-unlock › Optional wipe after 10 failures; pin-and-unlock › Vault state machine; secrets-and-clipboard › Failed re-authentication outcomes; security-settings › Wipe-after-failures option; vault-crypto › Attempts integrity key |

## Non-functional requirements (RNF)

| ID | Spec requirement(s) |
|---|---|
| RNF-01 | entries › Entry creation; vault-crypto › Key derivation labels; vault-crypto › Field encryption format; vault-crypto › Random IV on every encryption; vault-crypto › Database key form; entries › Database tied to the unlocked session; entries › Text encoding; entries › Database constraints of schema version 1 |
| RNF-02 | vault-crypto › PIN key derivation; vault-crypto › Device-bound secret; vault-crypto › Key derivation labels; vault-crypto › Vault Key wrapping; security-settings › Key derivation limits in the policy; pin-and-unlock › Vault creation with a PIN; pin-and-unlock › Unlock with PIN; pin-and-unlock › The PIN is never exposed as text; pin-and-unlock › Durable key file; sdk-concurrency › Serialized PIN verification; sdk-concurrency › One key derivation at a time; pin-and-unlock › Robust key file parsing |
| RNF-03 | pin-and-unlock › Biometric unlock |
| RNF-04 | pin-and-unlock › The PIN is never exposed as text; pin-and-unlock › Automatic and manual lock; secrets-and-clipboard › Reveal a secret; secrets-and-clipboard › Sensitive values in memory; secrets-and-clipboard › Ownership of secret arguments; secrets-and-clipboard › Secret value lifecycle; secrets-and-clipboard › Typed secrets in text fields; sdk-concurrency › Cancellation; sdk-concurrency › Lock during an operation; vault-crypto › PIN key derivation; vault-crypto › Vault Key wrapping; sdk-boundary › No key material in public signatures; entries › Database tied to the unlocked session; entries › Database closed on lock; entries › Forms discarded on lock |
| RNF-05 | secrets-and-clipboard › Screen and keyboard protection; sdk-boundary › Screen capture blocked; entries › Detail screen |
| RNF-06 | backup-and-wipe › Only backup channel; sdk-boundary › No system backup |
| RNF-07 | security-settings › SSL pinning demonstration; sdk-boundary › No network permission; quality-gates › Network permission gate |
| RNF-08 | pin-and-unlock › The PIN is never exposed as text; secrets-and-clipboard › Sensitive values in memory; quality-gates › Engineering rules enforced by static analysis (no logging in the SDK); quality-gates › Minified release build (release builds strip `android.util.Log` with R8); quality-gates › Consumer rules proven on minified code; sdk-boundary › Errors reveal nothing; quality-gates › Release smoke test on the minified app; quality-gates › Keep rule exceptions for the minified test build; quality-gates › Crashed instrumented runs fail; entries › Storage failures; entries › Text encoding |
| RNF-09 | secrets-and-clipboard › Screen and keyboard protection; secrets-and-clipboard › Typed secrets in text fields |
| RNF-10 | quality-gates › Secret scanning |
| RNF-11 | sdk-boundary › Fixed vault configuration; sdk-boundary › No key material in public signatures; sdk-concurrency › Main-safe public API; sdk-concurrency › One vault instance per process; sdk-boundary › Two-module split; › Explicit public API; › App has no crypto, database or network dependencies; › App cannot import SDK internals |
| RNF-12 | sdk-boundary › Explicit public API; › Versioned API dump; quality-gates › Public API check; sdk-concurrency › Cancellation; sdk-boundary › Typed results for fallible operations; sdk-boundary › Errors reveal nothing |
| RNF-13 | security-settings › Single security policy; security-settings › Key derivation limits in the policy; security-settings › Attempt and timing limits in the policy; sdk-boundary › Fixed vault configuration; sdk-boundary › Structural configuration equality; sdk-boundary › No replaceable security dependencies in the public API |
| RNF-14 | security-settings › SSL pinning demonstration (internal capability) |
| RNF-15 | quality-gates › Unit tests; › Instrumented tests on the minimum and a recent API level; › Consumer rules proven on minified code; › SDK coverage gate (≥ 80 % line coverage); vault-crypto › Independent test vectors |
| RNF-16 | quality-gates › CI on every pull request and the other `quality-gates` requirements, including quality-gates › Engineering rules enforced by static analysis; › Lint and static analysis; › Single local verification command; › Minified release build; › SDK coverage gate; quality-gates › Dependency verification |
| RNF-17 | entries › Non-destructive migrations; entries › Database constraints of schema version 1 |
| RNF-18 | vault-crypto › Database key form; pin-and-unlock › Unlock with PIN; pin-and-unlock › Biometric unlock; pin-and-unlock › Initialization state; sdk-concurrency › Main-safe public API |
| RNF-19 | entries › Vault list; entries › List read failures |
| RNF-20 | sdk-boundary › Supported platform levels; quality-gates › Instrumented tests on the minimum and a recent API level |
| RNF-21 | secrets-and-clipboard › Screen and keyboard protection (masked secrets announced as "oculto" ("hidden")); pin-and-unlock › Lockout countdown screen (countdown readable by TalkBack without per-second announcements); quality-gates › UI tests of the screens (content description on icon buttons, 48 dp touch targets); entries › Vault screen. **Gap:** the 4.5:1 text contrast has no requirement yet; it belongs in a UI accessibility capability |
| RNF-22 | sdk-boundary › Localized UI resources |
| RNF-23 | pin-and-unlock › Fixed keypad with TalkBack; quality-gates › UI tests of the screens |

## User stories (HU)

| ID | Spec requirement(s) |
|---|---|
| HU-01 | vault-crypto › PIN key derivation; vault-crypto › Device-bound secret; vault-crypto › Vault Key wrapping; pin-and-unlock › Vault creation with a PIN; › Trivial PIN rejection; › Vault state machine; › Initialization state; sdk-boundary › Initial vault state; pin-and-unlock › Screen driven by the vault state; › PIN screen flow; quality-gates › Release smoke test on the minified app |
| HU-02 | pin-and-unlock › Biometric unlock |
| HU-03 | pin-and-unlock › Biometric unlock |
| HU-04 | vault-crypto › PIN key derivation; vault-crypto › Vault Key wrapping; pin-and-unlock › Own keypad with shuffled layout; › Fixed keypad with TalkBack; › Unlock with PIN; › Vault state machine; pin-and-unlock › Screen driven by the vault state; › PIN screen flow; quality-gates › Release smoke test on the minified app |
| HU-05 | pin-and-unlock › Staggered lockout after failed attempts; › Optional wipe after 10 failures; › Lockout robust to reboots and time changes; secrets-and-clipboard › Failed re-authentication outcomes; pin-and-unlock › Attempt counted before verification; › Lockout countdown screen; vault-crypto › Attempts integrity key; quality-gates › Release smoke test on the minified app |
| HU-06 | pin-and-unlock › Automatic and manual lock; › Vault state machine; › Interaction tracking; › Lock check on return from background; pin-and-unlock › Screen driven by the vault state; entries › Forms discarded on lock |
| HU-07 | pin-and-unlock › Invalidated biometrics |
| HU-08 | vault-crypto › Field encryption format; entries › Entry creation; › Field validation; › Password strength indicator; entries › Register screens; quality-gates › Release smoke test on the minified app |
| HU-09 | vault-crypto › Field encryption format; entries › Entry creation; › Field validation; entries › Card expiry year; entries › Register screens |
| HU-10 | vault-crypto › Field encryption format; entries › Entry creation; › Field validation; › Password strength indicator; entries › Register screens |
| HU-11 | vault-crypto › Field encryption format; entries › Entry creation; › Field validation; entries › Register screens |
| HU-12 | vault-crypto › Field encryption format; entries › Vault list (also while locked); entries › List read failures; entries › Vault screen; quality-gates › Release smoke test on the minified app |
| HU-13 | vault-crypto › Field encryption format; entries › Search and filter; entries › Vault screen |
| HU-14 | vault-crypto › Field encryption format; entries › Entry detail; entries › Detail screen; quality-gates › Release smoke test on the minified app |
| HU-15 | entries › Entry editing |
| HU-16 | secrets-and-clipboard › Reveal a secret |
| HU-17 | secrets-and-clipboard › Secure copy to clipboard; › Clipboard clearing on lock; › Clipboard clearing without focus; › Pending clipboard clearing after process death |
| HU-18 | entries › Entry deletion; entries › Detail screen |
| HU-19 | password-generator › all requirements |
| HU-20 | security-settings › Real security status; › Configurable timeouts |
| HU-21 | security-settings › PIN change (atomic under cancellation); › Biometrics toggle; pin-and-unlock › Trivial PIN rejection |
| HU-22 | backup-and-wipe › Encrypted export; › Interrupted export leaves nothing |
| HU-23 | backup-and-wipe › Verified import; pin-and-unlock › Reset of an unrecoverable vault; pin-and-unlock › Unrecoverable screen |
| HU-24 | backup-and-wipe › Full vault wipe; pin-and-unlock › Reset of an unrecoverable vault; pin-and-unlock › Unrecoverable screen |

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

## Change `encryption-and-keys`

Every requirement added or modified by the change, with the requirements and user stories it covers. The capability `vault-crypto` is new as a whole and internal to `:vault-sdk`: its requirements are proven by tests against official vectors, and no public entry point uses them until change 3 (creation and unlock) and change 4 (entries). Rows marked **new** are added requirements; the others modify an existing requirement. The RF/RNF/HU come from the tags in the spec deltas; HU entries in parentheses are derived from the RF through the tables above.

| Capability › Requirement | RF | RNF | HU |
|---|---|---|---|
| vault-crypto › PIN key derivation (new) | — | RNF-02, RNF-04 | HU-01, HU-04 |
| vault-crypto › Device-bound secret (new) | RF-01 | RNF-02 | HU-01 |
| vault-crypto › Key derivation labels (new) | — | RNF-01, RNF-02 | — |
| vault-crypto › Vault Key wrapping (new) | RF-01 | RNF-02, RNF-04 | HU-01, HU-04 |
| vault-crypto › Field encryption format (new) | — | RNF-01 | HU-08 to HU-14 |
| vault-crypto › Random IV on every encryption (new) | — | RNF-01 | — |
| vault-crypto › Database key form (new) | — | RNF-01, RNF-18 | — |
| vault-crypto › Independent test vectors (new) | — | RNF-15 | — |
| sdk-boundary › Typed results for fallible operations (new) | — | RNF-12 | — |
| sdk-boundary › Errors reveal nothing (new) | — | RNF-08, RNF-12 | — |
| sdk-boundary › Fixed vault configuration (new) | — | RNF-11, RNF-13 | — |
| sdk-boundary › Structural configuration equality (new) | — | RNF-13 | — |
| sdk-boundary › No key material in public signatures (new) | — | RNF-04, RNF-11 | — |
| security-settings › Single security policy | — | RNF-13 | — |
| security-settings › Key derivation limits in the policy (new) | RF-25 | RNF-02, RNF-13 | (HU-22) |
| security-settings › Attempt and timing limits in the policy (new) | RF-04, RF-15 | RNF-13 | (HU-05, HU-16) |
| quality-gates › Instrumented tests on the minimum and a recent API level | — | RNF-15, RNF-20 | — |
| quality-gates › Minified release build (new) | — | RNF-08, RNF-16 | — |
| quality-gates › Consumer rules proven on minified code (new) | — | RNF-08, RNF-15 | — |
| quality-gates › SDK coverage gate (new) | — | RNF-15, RNF-16 | — |

Gaps closed by this change: RNF-12 "typed `sealed` results instead of exceptions" (sdk-boundary › Typed results for fallible operations), RNF-15 "≥ 80 % line coverage" (quality-gates › SDK coverage gate) and RNF-08 "release builds strip debug logs with R8" (quality-gates › Minified release build).

## Change `create-and-unlock`

Every requirement added or modified by the change, with the requirements and user stories it covers. Rows marked **new** are added requirements; the others modify an existing requirement. The RF/RNF/HU come from the tags in the spec deltas; HU entries in parentheses are derived from the RF through the tables above. The change builds creation, unlock, lock and lockout end to end in the SDK and the app; biometrics, `ReAuthenticator` and `SecuritySettings` stay out of it.

| Capability › Requirement | RF | RNF | HU |
|---|---|---|---|
| pin-and-unlock › Vault creation with a PIN | RF-01 | RNF-02 | HU-01 |
| pin-and-unlock › Automatic and manual lock | RF-05, RF-06 | RNF-04 | HU-06 |
| pin-and-unlock › Optional wipe after 10 failures | RF-28 | — | HU-05 |
| pin-and-unlock › Attempt counted before verification (new) | RF-04 | — | HU-05 |
| pin-and-unlock › Screen driven by the vault state (new) | RF-01, RF-03, RF-05 | — | HU-01, HU-04, HU-06 |
| pin-and-unlock › PIN screen flow (new) | RF-01, RF-03a | — | HU-01, HU-04 |
| pin-and-unlock › Lockout countdown screen (new) | RF-04 | RNF-21 | HU-05 |
| pin-and-unlock › Unrecoverable screen (new) | RF-26, RF-27 | — | HU-23, HU-24 |
| pin-and-unlock › Robust key file parsing (new) | RF-23 | RNF-02 | (HU-05, HU-21) |
| vault-crypto › Attempts integrity key (new) | RF-04, RF-28 | — | HU-05 |
| quality-gates › Release smoke test on the minified app (new) | — | RNF-08 | HU-01, HU-04, HU-05 |
| quality-gates › Keep rule exceptions for the minified test build (new) | — | RNF-08 | — |
| quality-gates › Crashed instrumented runs fail (new) | — | RNF-08 | — |
| quality-gates › UI tests of the screens (new) | — | RNF-21, RNF-23 | — |

Gaps closed or narrowed by this change: RNF-21 touch targets and icon-button labels (quality-gates › UI tests of the screens) and TalkBack-readable countdown (pin-and-unlock › Lockout countdown screen); the 4.5:1 contrast gap remains. The risk of the instrumented gate passing on a crashed run (found in task 4.1) is closed by quality-gates › Crashed instrumented runs fail.

## Change `entries-core`

Every requirement added or modified by the change (change 4a of the entries work), with the requirements and user stories it covers. Rows marked **new** are added requirements; the others modify an existing requirement. The change has no REMOVED requirements. The RF/RNF/HU come from the tags in the spec deltas; HU entries in parentheses are derived from the RF through the tables above. The change builds the encrypted database, list, search, creation, detail and deletion in the SDK and the Vault, Register and Detail screens in the app; re-authentication, reveal, copy and editing stay out of it (change 4b), and so do the Generator and the strength bar (change 4c).

| Capability › Requirement | RF | RNF | HU |
|---|---|---|---|
| entries › Search and filter | RF-11, RF-12 | — | HU-13 |
| entries › Vault list | RF-10 | RNF-19 | HU-12 |
| entries › Database tied to the unlocked session (new) | RF-05, RF-08 | RNF-01, RNF-04 | (HU-06, HU-08 to HU-11) |
| entries › Database closed on lock (new) | RF-05, RF-06 | RNF-04 | (HU-06) |
| entries › Storage failures (new) | RF-08, RF-17 | RNF-08 | (HU-08 to HU-11, HU-18) |
| entries › List read failures (new) | RF-10 | RNF-19 | HU-12 |
| entries › Text encoding (new) | RF-09 | RNF-01, RNF-08 | (HU-08 to HU-11) |
| entries › Card expiry year (new) | RF-09 | — | HU-09 |
| entries › Database constraints of schema version 1 (new) | — | RNF-01, RNF-17 | — |
| entries › Vault screen (new) | RF-10, RF-11, RF-12 | RNF-21 | HU-12, HU-13 |
| entries › Register screens (new) | RF-08, RF-09 | — | HU-08 to HU-11 |
| entries › Detail screen (new) | RF-13, RF-17 | RNF-05 | HU-14, HU-18 |
| entries › Forms discarded on lock (new) | RF-05, RF-14 | RNF-04 | HU-06 |
| quality-gates › Release smoke test on the minified app | — | RNF-08 | HU-01, HU-04, HU-05, HU-08, HU-12, HU-14 |
| quality-gates › Dependency verification (new) | — | RNF-16 | — |

Still open after this change: entries › Password strength indicator (RF-18, HU-08, HU-10) stays unmet until change 4c, which adds the strength bar and the Generator; entries › Entry editing (RF-14, HU-15) stays unmet until change 4b, which adds `ReAuthenticator`, `AuthToken` and the Edit screen. The RNF-21 4.5:1 contrast gap remains.
