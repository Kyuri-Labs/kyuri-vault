## 1. Dependencies, Room setup and public API

- [x] 1.1 (implementer) Verify on Google Maven and add to the catalog:
  - `androidx.room` 2.8.5 (runtime, compiler, Gradle plugin, `room-testing`) for `:vault-sdk` only;
  - the KSP plugin in `:vault-sdk`.

  Also confirm that `OutlinedSecureTextField` exists in the Material 3 version of the current BOM (design, Open Questions). Then:
  - check that `checkForbiddenDependencies` still passes on `:app`;
  - record the versions and the date in `oss-tech-stack.md` §3, and fix the KSP row so it says "Room and Hilt" in both places.
- [x] 1.2 (implementer) Room skeleton (design D1):
  - an `internal` `VaultDatabase` at version 1 with the five entities of `oss-local-database.md` §8;
  - schema export to `vault-sdk/schemas/`, committed;
  - `setQueryCoroutineContext(dispatchers.io)`.

  Verify that `vault-sdk.api` gains no Room or generated class. If it does, exclude `com.kyuri.vault.internal.**` from the ABI dump and record why in `oss-tech-stack.md`.
- [x] 1.3 (implementer) [`sdk-api-change`] Public types of design D8:
  - `KyuriVault.entries`;
  - the `com.kyuri.vault.entries` package without `loadForEdit` and `update`;
  - `VaultError.Validation`.

  Back them with an implementation that returns `Failure(InvalidState)` until group 2. Then:
  - update `vault-sdk.api`;
  - add contract tests: exhaustive `when` over `EntryDetail` and `EntryDraft`, `toString` of every draft without secrets, no `[B` or Room type in signatures;
  - update the status rows of `oss-sdk-api.md`, marking `loadForEdit` and `update` as "Planned (change 4b)".
- [x] 1.4 (implementer) Verification: `./gradlew verifyLocal` and `./gradlew :vault-sdk:checkKotlinAbi`.

## 2. SDK storage and entries

- [x] 2.1 (implementer) [crypto review] `SessionStorage` (design D2):
  - lazy open under a `Mutex`, deriving the DB key and the field key from the session's `VaultKeyHolder`;
  - leases;
  - close after the session ends, on IO in `vaultScope`, then the raw key is zeroed and the field key released;
  - new leases refused once the session ends;
  - the close deadline (2 s, monotonic): at the deadline the database is closed and the raw key zeroed even with a lease held;
  - `awaitClosed()`, awaited by `VaultEraser` before it deletes the database files;
  - `SQLiteFullException` mapped to `Storage(DISK_FULL)` and other SQLite errors to `Storage(DATABASE)`, on open.

  Tests, with virtual time where timing matters:
  - an operation while `Locked` returns `Failure(Locked)` and does not open the database;
  - the state is `Locked` before the close starts, and a new operation during the close returns `Failure(Locked)`;
  - lock with no running operation closes the database and zeroes the raw key;
  - lock during a leased operation closes when the lease returns, and the operation returns `Failure(Locked)`, also when its commit had finished;
  - a hung operation that ignores cancellation: at the deadline the database is closed and the key zeroed, and when it unblocks it returns `Failure(Locked)`;
  - the caller's own cancellation rethrows `CancellationException`;
  - wipe right after a lock waits for the close.

  Instrumented:
  - first, before the close-deadline code: on `sqlcipher-android`, closing the database while another thread holds a connection in an open write transaction neither throws nor blocks, rolls the transaction back, and opens no new connection (design D2). If it fails, stop and report to the orchestrator;
  - a hung write closed at the deadline leaves no row;
  - the first bytes of the created file are not the SQLite header;
  - "Memory cleared" (database-key part) passes. Update `oss-local-database.md` §2.2 with the lifecycle and the `DISK_FULL` mapping.
- [x] 2.2 (implementer) Constraints as triggers (design D3), created in `RoomDatabase.Callback.onCreate`, and the indices of the entities (design D4).
  - The test helper `assertConstraints(db, version)` with the expected trigger names of each schema version, read from `sqlite_master`, for reuse by every future migration test.
  - Instrumented schema test: a fresh database matches the exported schema; `assertConstraints` passes on it; removing one trigger makes it fail; one invalid row per rule is rejected; the cascade deletes the detail row.
  - Update `oss-local-database.md` §5 (indices, triggers instead of `CHECK`), §8 and §9 (triggers in migrations).
- [x] 2.3 (implementer) Validation (design D7 and the "Card expiry year" requirement): the full §6 table, Luhn, the two-digit year, the expiry month boundary, the Wi-Fi rules and the UTF-8 note size without a `String`.
  - Unit tests: every scenario of "Field validation" and "Card expiry year", the limits (0, 1, 100, 101 characters; 12 and 19 digits; 8, 63 and 64 characters; 64 KiB and 64 KiB + 1 byte), and an injected date for the expiry.
- [x] 2.4 (implementer) [crypto review] `create` and `delete` (design D5):
  - UUID v4 id;
  - UTF-8 encoding of secrets into a `ByteArray` zeroed in `finally`;
  - `FieldCipher.encrypt` on the default dispatcher;
  - one `withTransaction` on IO;
  - trimmed names, `NULL` empty username, `card_last4`;
  - `VaultClock.now()` timestamps.

  Instrumented tests:
  - each entry type round-trips its non-secret fields;
  - every secret column holds `0x01 ‖ IV ‖ ct ‖ tag`, and a scan of the database file finds no plaintext secret or note text;
  - the IVs differ between entries;
  - a failing detail insert leaves no `entries` row;
  - `PRAGMA max_page_count` forces `DISK_FULL` on save, with nothing written;
  - `delete` cascades, and an unknown id returns `NotFound`;
  - lock during `create` leaves either the whole entry or nothing.
- [x] 2.5 (implementer) `observeSummaries` and `getDetail` (design D4 and D6):
  - the summary query with joins;
  - the in-memory type filter and the search that ignores case and diacritics (NFD, combining marks removed, `lowercase(Locale.ROOT)`), with `%` and `_` matched literally and the normalized names cached per emission;
  - an empty list while not `Unlocked`, re-emitted after unlock;
  - `EntryDetail` with `SecretRef`s and `isExpired`;
  - `EntrySubtitle` from the plaintext columns (username, `card_last4`, security), `null` for notes and empty usernames.

  Tests:
  - every scenario of "Vault list", "Search and filter" and "Entry detail";
  - "nandu" finds "Ñandú", "CAFE" finds "Café", and "ñ" finds "Ñandú" (the query is normalized too);
  - searching a card's last 4 digits or "WPA3" finds nothing unless the name contains them ("Subtitle not searched");
  - instrumented timing: list and filter 1,000 entries in under 100 ms on both CI API levels (RNF-19);
  - a test that no `FieldCipher.decrypt` call happens while listing, searching or reading a detail.
- [x] 2.8 (implementer) [crypto review] [`sdk-api-change`] User decisions of 2026-12-10 (design D8 and D12):
  - `observeSummaries` returns `Flow<VaultResult<List<EntrySummary>>>`: `Success(emptyList())` while not `Unlocked`, `Failure(Storage(...))` when the database cannot be opened or read, and a new attempt on the next unlock;
  - `ValidationError.InvalidCharacters` on any text field with an unpaired surrogate; `encodeUtf8` with `REPORT`; an internal `decodeUtf8` with `REPORT` that returns a `CharArray`, zeroes its buffers on every path and maps a decoding failure to `Storage(DATABASE)`.

  Update `vault-sdk.api`, the contract tests and `oss-sdk-api.md` (the `observeSummaries` signature and KDoc, the new error code). Tests:
  - every scenario of "List read failures" and "Text encoding", including a name, username, password and note with emoji and other characters outside the BMP that are stored and read back identical (secrets decrypted and decoded in the test);
  - a decoding failure and an encoding failure zero their buffers, and neither the error nor its `toString` holds the content or the position.
- [x] 2.6 (orchestrator) [crypto review] [`android-security-review`, `kotlin-coroutines`] Line-by-line review of groups 1 and 2, task 2.8 included: key derivation and zeroing, lease and close ordering, plaintext buffers, error mapping without details, dispatchers, cancellation.
- [x] 2.7 (implementer) Verification: `./gradlew verifyLocal`, `./gradlew :vault-sdk:connectedDebugAndroidTest :vault-sdk-r8test:connectedDebugAndroidTest` on API 30 and 36, and `vaultSdkCoverageVerification` (≥ 80 %).

## 3. Dependency verification

- [x] 3.1 (implementer) Generate `gradle/verification-metadata.xml` with SHA-256 for every configuration and plugin used by `verifyLocal`, `assembleRelease`, the instrumented and `qa` builds, and the coverage task (design D11).
  - Show that changing one checksum by hand fails the build, and that a fake new dependency fails with its name.
  - A CI step that runs only on failure: when the log contains Gradle's "Dependency verification failed", it prints the exact regeneration command (the same tasks as CI), what to review (artifact, version, repository, checksum diff) and the link to `CONTRIBUTING.md`. Prove it on a branch with a tampered checksum, and verify that the YAML parses.
  - Write the review-then-regenerate procedure in `CONTRIBUTING.md`, including Dependabot pull requests and the rule that the file is never regenerated by a workflow. `oss-tech-stack.md` §5 points to it and the §10 row is marked done.
- [x] 3.2 (implementer) Verification: `./gradlew verifyLocal` and `./gradlew assembleRelease` on a clean Gradle cache (`--refresh-dependencies`).

## 4. App screens

- [x] 4.1 (orchestrator) Export the Figma frames of "Bóveda" (Vault), "Registro" (Register) and "Detalle" (Detail) and record the layout notes for the implementer in `figma-notes.md`: nodes, tokens, components, states, and the decisions on the divergences.
- [x] 4.2 (implementer) Navigation and wiring (design D9):
  - the `EntryCreate` and `EntryDetail(id)` keys under `VAULT`;
  - `VaultModule` provides `EntryRepository`;
  - the `UserMessages` holder.

  Tests:
  - `RootViewModel` tests that a lock replaces a stack holding a form or a detail;
  - the unlock that follows shows the Vault screen ("Forms discarded on lock").
- [x] 4.3 (implementer) [`compose-screen`, `edge-to-edge`] Vault screen:
  - list items with a type icon, name, the formatted `EntrySubtitle` or "Modificado <fecha>" in the device's date format, and the type label;
  - search box; the single-choice type filter row (`figma-notes.md`, decision 1), hidden on an empty vault; empty state with a create button; "Sin resultados para …" ("No results for …") and "Sin resultados" with "Limpiar filtros"; create button; lock button kept;
  - the search text in `SavedStateHandle`;
  - the "No se pudo leer la bóveda" ("The vault could not be read") state for a `Failure` of the observed list, without the empty-vault create button.

  Compose UI tests cover every scenario of "Vault screen" and the subtitle, date and "Empty vault" scenarios of "Vault list", including TalkBack selected state and 48 dp targets of the chips. ViewModel tests use a fake repository.
- [x] 4.4 (implementer) [`compose-screen`] [crypto review] Register screen:
  - the type selector keeping the name, and the four forms;
  - `OutlinedSecureTextField` fields owned by the ViewModel, never saveable;
  - validation on each change through a temporary draft closed in `finally`;
  - Save disabled with errors, warnings shown, the unsaved-changes dialog, "Abierta" ("Open") hiding the password, the note size counter;
  - `InvalidCharacters` shown on its field as "Contiene caracteres no válidos. Vuelve a escribirlo en lugar de pegarlo." ("Contains invalid characters. Type it again instead of pasting it.");
  - secret fields cleared after save, on type change and in `onCleared`.

  No regenerate icon and no strength bar (change 4c). Tests:
  - Compose UI tests cover every scenario of "Register screens", "Forms discarded on lock" and the field-validation messages;
  - ViewModel tests check that every draft built is closed and that no secret reaches a `String` or the `SavedStateHandle`.
- [x] 4.5 (implementer) [`compose-screen`] Detail screen:
  - the per-type layouts, with `•••• 1234` for cards;
  - masked secrets announced as "oculto" ("hidden");
  - the modification date;
  - deletion with a dialog that names the entry, and "Entrada eliminada" ("Entry deleted") on the Vault screen;
  - `NotFound` goes back silently.

  No reveal, copy or edit control (change 4b). Compose UI tests cover every scenario of "Detail screen" and "Entry deletion".
- [x] 4.6 (implementer) Strings in `values/` (Spanish) and `values-en/` for the three screens. The accessibility helper runs on every new screen test (content descriptions, 48 dp targets).
- [x] 4.7 (orchestrator) [`compose-screen`, `android-security-review`] Review of the app diff:
  - UDF, no `Context` in ViewModels;
  - secrets never in a `String` or saved state, and drafts closed;
  - `FLAG_SECURE`, accessibility;
  - the app imports nothing from `internal`.
- [x] 4.7.1 (implementer) [`compose-screen`, `android-security-review`] Findings of review 4.7 (user decisions of 2026-12-11 in design D9):
  - Detail of a note: a "Contenido" ("Content") row with the fixed mask, announced as "oculto" ("hidden"), through the existing `MaskedField` (new label string in `values/` and `values-en/`). The UI test checks the row, its "oculto" description and that no content is requested.
  - Typing obfuscation: the secret fields use `TextObfuscationMode.RevealLastTyped` only when `Settings.System.TEXT_SHOW_PASSWORD` is on, otherwise `Hidden`. Read in the UI layer (a composable helper, never the ViewModel); an unreadable setting counts as off. UI tests drive both modes through a parameter of the stateless screen, not the system setting.
  - Keyboard learning: a shared `NoPersonalizedLearning` composable in `app/ui` on `InterceptPlatformTextInput` (Compose 1.12 has no modifier form) that adds `EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING` after the default `createInputConnection`. Applied to every secret field and the note field; the note field moves to `KeyboardType.Text`, autocorrect off, no capitalization. An instrumented test checks the flag on the `EditorInfo` of a focused secret field and of the note field.
- [x] 4.8 (implementer) Verification: `./gradlew verifyLocal` and `./gradlew :app:connectedDebugAndroidTest` on API 30 and 36.

## 5. Release smoke test

- [x] 5.1 (implementer) Extend `MinifiedSmokeTest` (design D10): after unlocking, it creates a Login with a name and a password, finds it in the list, opens the detail, and checks the name and the absence of the password text. New `qa` test tags. Keep `checkR8TestRules` passing with no new keep rule for app or SDK code.
- [x] 5.2 (orchestrator) [`r8-analyzer`] Review the merged keep rules with Room added; confirm that no rule exists only to make a test pass.
- [x] 5.3 (implementer) Verification: the minified smoke test (`-Pkyuri.minifiedTests=true :app:connectedQaAndroidTest`) on API 30 and 36, and `./gradlew assembleRelease`.

## 6. Change plan and traceability

- [x] 6.1 (orchestrator, during planning) `oss-tech-stack.md` §10: the 4a, 4b and 4c plan of design "Change plan"; the dependency-verification and smoke-test rows point to 4a. `oss-local-database.md` §2.2: the `DISK_FULL` note points to 4a. Group 3 and task 5.1 mark those rows done.
- [x] 6.2 (orchestrator, during planning) `oss-sdk-api.md`: "re-authentication change" replaced by "change 4b", the passphrase generator assigned to change 4c, `EntryDraft` to change 4a.
- [x] 6.3 (implementer) `traceability.md`: a section for this change with every requirement of the deltas. Note that "Password strength indicator" stays open until 4c, and "Entry editing" until 4b. Verify that every requirement header of the deltas appears.
- [x] 6.4 (orchestrator) Review the documentation diff against the specs.

## 7. Integration

- [ ] 7.1 (orchestrator) Run:
  - `openspec validate entries-core --strict`;
  - `./gradlew verifyLocal`;
  - the instrumented tests of all modules on API 30 and 36;
  - the minified smoke test;
  - the coverage gate.

  Done when all pass.

## Workflow follow-up

- The user reviews the diff; no commit is made without explicit approval.
- After the pull request has every CI job green, run `openspec verify` and archive the change.
- Then propose change 4b (re-authentication, reveal, clipboard, editing).
