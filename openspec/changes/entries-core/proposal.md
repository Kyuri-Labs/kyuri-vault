## Why

After change `create-and-unlock` the vault can be created, unlocked and locked, but it stores nothing: there is no database schema, `KyuriVault` has no `entries` member and the Vault screen is an empty placeholder. This change delivers the first stored data: the encrypted database, the four entry types, and the screens to list, register, view and delete entries.

Change 4 of the plan ("entries and screens") is split into three changes, so that each one stays reviewable and the cryptographic parts get a focused review:

| Change | Scope |
|---|---|
| **4a `entries-core` (this change)** | Room schema over SQLCipher, entries in the SDK (create, validate, list, search, detail, delete), the "Bóveda" (Vault), "Registro" (Register) and "Detalle" (Detail) screens with secrets hidden. The minified smoke test creates and reads an entry. |
| 4b | Re-authentication with the PIN (`ReAuthenticator`, atomic single-use `AuthToken`), reveal, secure clipboard (review H17 algorithm) and the "Edición" (Edit) screen. All `[crypto review]`. |
| 4c | The "Generador" (Generator), as a tab and from the password field of Register and Edit, plus the password strength bar. |

## What Changes

**SDK (`:vault-sdk`), before the app:**
- **Database:**
  - Room 2.8.5 over `sqlcipher-android`, schema version 1 exported to `vault-sdk/schemas/`;
  - the five tables of `oss-local-database.md` §4, with the §5 `CHECK` rules enforced in the database;
  - `PRAGMA foreign_keys` and `secure_delete` on.
- **Database lifecycle `[crypto review]`:**
  - the database opens only inside an unlocked session, on first use;
  - the DB key (`kyuri/db/v1`) and the field key (`kyuri/field/v1`) are derived from the Vault Key at that moment and owned by the session;
  - locking closes the database once in-flight operations end, then zeroes the raw key; wipe and reset wait for that close before deleting files;
  - a full disk maps to `Storage(DISK_FULL)`, at open time and on writes.
- **Entries `[crypto review]` for the write path:**
  - `create` in one transaction, encrypting each secret with `FieldCipher` (AES-256-GCM, fresh IV, AAD `entry_id:column:ver`);
  - `validate` with the §6 rules, including the two-digit expiry year;
  - `observeSummaries` with search and type filter, never decrypting, empty while not `Unlocked`;
  - `getDetail` with secrets as `SecretRef`;
  - `delete` in cascade.
- **Public API, all additive:**
  - `KyuriVault.entries: EntryRepository` without `loadForEdit` and `update` (they need `AuthToken`, change 4b);
  - the `com.kyuri.vault.entries` types of `oss-sdk-api.md` §3.5;
  - `VaultError.Validation(report)`.

**App (`:app`), after the SDK:**
- "Bóveda" (Vault): the entry list, search box, type filter, empty state with a create button, "Sin resultados para …" ("No results for …"), and the lock button.
- "Registro" (Register): the four forms with type selector, field errors and warnings, and a confirmation when leaving with unsaved changes. Secret fields follow review H22: secure text field, characters copied into a `SecretValue` without a `String`, field cleared after the hand-off and on lock, never in saved instance state. No regenerate icon and no strength bar until change 4c.
- "Detalle" (Detail): non-secret values, masked secrets with no reveal, copy or edit control (change 4b), modification date, and deletion with a dialog that names the entry.
- Spanish and English strings; Figma pages "Bóveda", "Registro" and "Detalle" are the visual reference.

**Quality gates:**
- The minified smoke test also creates a Login entry through the UI and reads it back in the list and the detail.
- Gradle dependency verification (`gradle/verification-metadata.xml`), deferred to change 4 by the tech stack plan, since Room completes the dependency set.

## Capabilities

### New Capabilities
None. Entries belong to the existing `entries` capability.

### Modified Capabilities
- `entries`:
  - new requirements for the database lifecycle tied to the session, storage failures, the expiry year, the database-level constraints of schema version 1, and the Vault, Register and Detail screens;
  - the password strength indicator requirement is unchanged and stays unmet until change 4c.
- `quality-gates`:
  - the release smoke test also creates and reads an entry;
  - new requirement for Gradle dependency verification.

## Impact

- **SDK public API:** yes, additive (`KyuriVault.entries`, package `com.kyuri.vault.entries`, `VaultError.Validation`). `vault-sdk.api` and `oss-sdk-api.md` are updated in the same change (`sdk-api-change` skill).
- **Closed decisions:** none changed. Room 2.8.5 with `sqlcipher-android` and the field encryption format are the ones already decided.
- **Code:** `:vault-sdk` internal `storage` (Room database, DAOs, entities) and `entries` packages, session resources; `:app` new screens, ViewModels, navigation keys and strings.
- **Dependencies:** `androidx.room` runtime, compiler (KSP) and Gradle plugin, and `room-testing` for tests, in `:vault-sdk` only. The app gains no encryption, database or network dependency (`checkForbiddenDependencies` keeps passing).
- **Docs:** `oss-local-database.md` (§4 to §9: indices, constraints as triggers, search in memory, lifecycle), `oss-sdk-api.md`, `oss-tech-stack.md` (versions, change plan 4a/4b/4c, dependency verification), `traceability.md`.
- **Requirements covered:** RF-08, RF-09, RF-10, RF-11, RF-12, RF-13, RF-17; RNF-01, RNF-17, RNF-19; HU-08 to HU-14 and HU-18 (HU-08 and HU-10 without the strength bar).
- **Out of scope:**
  - `ReAuthenticator`, `AuthToken`, reveal, copy and clipboard, editing (HU-15, HU-16, HU-17): change 4b;
  - the Generator and the strength indicator (HU-19, RF-18 to RF-21): change 4c;
  - the bottom bar with Vault, Generator and Security (it arrives with the second tab in change 4c);
  - biometrics, the Security screen, backup and full wipe actions.
