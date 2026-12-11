## Context

See proposal.md for the motivation and the scope.

Current state, from change `create-and-unlock` and earlier:
- `:vault-sdk` has `FieldCipher` (AES-256-GCM, format `ver ‖ IV ‖ ct ‖ tag`, AAD `entry_id:column:ver`), `KeyHierarchy.deriveDbKey` and `deriveFieldKey` (HKDF `kyuri/db/v1`, `kyuri/field/v1`), `RawDatabaseKey` and `SqlCipherFactory`. None of them is called from production code yet; only tests use them.
- `SessionHost` owns the `ActiveSession` (epoch, `Job`, `VaultKeyHolder`). `lock` is synchronous: it moves the state first, then cancels the session job and zeroes the Vault Key.
- `VaultEraser` deletes `vault.keys`, the database files and the Keystore keys, in that order. `VaultLoader` treats a database file without `vault.keys` as a leftover.
- `:app` has Navigation 3 with a `RootViewModel` that rebuilds the back stack from `VaultState`, and a placeholder `VaultScreen` with a lock button.
- No Room dependency, no schema, no `entries` package, no `gradle/verification-metadata.xml`.

Binding inputs:
- `entries` spec (existing requirements plus this change's delta), `secrets-and-clipboard` › "Typed secrets in text fields" (review H22), `sdk-concurrency` (main safety, cancellation, lock during an operation), `pin-and-unlock` › "Automatic and manual lock" ("Memory cleared": the database key is zeroed once the database is closed).
- `oss-local-database.md` §3 to §9 and `oss-sdk-api.md` §3.5.

## Change plan

Change 4 of the plan ("entries and screens") is split in three, decided by the user on 2026-12-10:

| Change | Scope | Review |
|---|---|---|
| **4a `entries-core`** (this one) | Room schema over SQLCipher; `EntryRepository` without `loadForEdit` and `update`; Vault list, Register (four forms) and Detail with secrets hidden; deletion; dependency verification; the smoke test creates and reads an entry. | `[crypto review]` on the database lifecycle and the write path. |
| **4b** | `ReAuthenticator` with the PIN and an atomic single-use `AuthToken`; `secrets.reveal` and `RevealedSecret`; `SecureClipboard` with the review H17 algorithm and `clipboard.pending`; `loadForEdit`, `update` and the Edit screen; the reveal, copy and edit controls of the Detail screen. | Everything `[crypto review]`. |
| **4c** | `PasswordGenerator` (random, Wi-Fi, passphrase with the EFF list), the Generator tab and the bottom bar, the regenerate icon in the password fields of Register and Edit, `copyGenerated`, the strength bar (RF-18). | Generator randomness `[crypto review]`. |

Change 5 (backup, full wipe actions, SBOM, release signing) is unchanged. Biometrics and the Security screen remain unassigned.

## Goals / Non-Goals

**Goals:**
- Entries stored encrypted at rest at both layers, with the database open only inside an unlocked session and its key zeroed after close.
- A write is atomic: an entry is never left without its detail, also on lock, cancellation or a full disk.
- Listing and searching never decrypt; 1,000 entries list and filter in under 100 ms (RNF-19).
- The first real screens of the vault, built to the engineering standards, and the smoke test reading an entry on minified code.

**Non-Goals:**
- Decrypting any secret. In 4a no production code path calls `FieldCipher.decrypt`; it arrives with reveal and edit in 4b.
- Migrations. Version 1 is the first schema; the migration test harness is set up, but there is nothing to migrate yet.

## Decisions

### D1. Room 2.8.5 over `sqlcipher-android`, schema exported
**Decision:**
- `:vault-sdk` gets `androidx.room:room-runtime`, `room-compiler` through KSP, and the Room Gradle plugin with `schemaDirectory("$projectDir/schemas")`. `room-testing` goes to androidTest. Versions are re-verified on Google Maven by task 1.1.
- The database is built with `openHelperFactory(SupportOpenHelperFactory(rawKey))`, so SQLCipher receives the raw key `x'<64 hex>'` exactly as today. The key-length check and the error mapping of `SqlCipherFactory` move to the Room open path; the plain `SupportSQLiteOpenHelper` path is kept only where tests still need it.
- `setQueryCoroutineContext(dispatchers.io)` makes Room run on the injected IO dispatcher, so no Room executor escapes `VaultDispatchers`.
- No `fallbackToDestructiveMigration`; `exportSchema = true`.
- `VaultDatabase`, the DAOs and the entities are `internal`. If KSP generates public `_Impl` classes, task 1.2 excludes `com.kyuri.vault.internal.**` from the ABI dump rather than leaking them into `vault-sdk.api`.

**Alternatives:** raw `SupportSQLiteDatabase` with hand-written SQL. It avoids an annotation processor, but Room is a closed decision, and it gives the invalidation tracker that the observed list needs.

### D2. Session storage: lazy open, leases, close after lock
The database belongs to one session. A new internal `SessionStorage`, created with every `ActiveSession`, owns the open database and the field key.

- **Open:** lazily, on the first entry operation of the session, under a `Mutex`.
  - The DB key and the field key are derived from the session's `VaultKeyHolder`.
  - The raw key array is kept alive for the session, because `sqlcipher-android` keeps the reference (`oss-local-database.md` §2.2).
  - Lazy opening keeps the crypto-reviewed unlock path unchanged and keeps unlock fast.
- **Leases:** every operation takes a lease before using the database and returns it in `finally`. The inner flow of `observeSummaries` holds a lease while it is collected.
- **Close:** `SessionHost.lock` stays synchronous and moves the state to `Locked` first, as today. Ending the session cancels the session job and marks the storage closing; from then on a new lease is refused, so a new operation returns `Failure(Locked)` without touching the database. When the last lease returns, a close runs in `vaultScope` on the IO dispatcher, then zeroes the raw key and releases the field key. The Vault Key is zeroed by the session end as today, which is safe because both derived keys are already derived.
- **Close deadline:** the close waits for the leases for at most `CLOSE_DEADLINE` (2 s, measured with the monotonic clock; virtual time in tests). At the deadline it closes the database anyway and zeroes the raw key, even with a lease still held:
  - the connection pool closes idle connections at once and a busy one when it is released, and an uncommitted transaction on a closed connection is rolled back, so a hung write leaves no partial entry;
  - SQLCipher uses the key only when a connection opens, so zeroing it does not disturb a connection that is already open, and the closed pool opens no new one;
  - the hung operation returns `Failure(Locked)` when it unblocks, because its session epoch has changed.

  The first two points are the documented behavior of the Android framework pool, from which `sqlcipher-android` derives. Task 2.1 checks them on `sqlcipher-android` itself with an instrumented test before anything relies on them. If a close with a busy connection throws or blocks there, the orchestrator decides the fallback before the task continues.
- **Coherence with review H15** (`sdk-concurrency` › "Lock during an operation"): every operation running at the lock returns `Failure(Locked)`, including one whose commit finished just before. Its entry is then stored whole, never partially. No operation returns `Success` after a lock.
- **Wait for close:** `SessionStorage` exposes `awaitClosed()`. `VaultEraser` awaits the last session's close before deleting the database files, so wipe and reset never delete an open database.
- **Operations:** they run in a child of the session job, so a lock cancels them. When the caller is still active but the session job was cancelled, the operation returns `Failure(Locked)`. When the caller itself was cancelled, the `CancellationException` is rethrown. This is the same split that unlock already uses (`engineering-standards-alignment` design D7).

**Alternatives:**
- *Wait for the leases without a deadline.* Simpler, but a hung operation would keep the key in memory indefinitely after the user locked.
- *Open on unlock.* Simpler ownership, but it adds database work to the unlock critical section and changes crypto-reviewed code.
- *Close synchronously inside `lock`.* It would block the caller, possibly the main thread, on a running query.

### D3. `CHECK` rules as triggers
Room creates the tables from the entities and cannot emit `CHECK` clauses, and SQLite cannot add a `CHECK` to an existing table.

**Decision:** the `CHECK` rules of `oss-local-database.md` §5 become `BEFORE INSERT` and `BEFORE UPDATE` triggers that `RAISE(ABORT)`. They are created in `RoomDatabase.Callback.onCreate`, which runs in the same transaction as table creation. Room's schema validation ignores triggers, so they do not interfere with it.

The exported Room schema does not record triggers, so matching it proves nothing about them. A test helper, `assertConstraints(db, version)`, holds the expected trigger names per schema version and checks them in `sqlite_master`. Tests:
- a fresh database matches the exported schema;
- `assertConstraints` passes on a fresh database;
- each rule rejects one invalid row.

Every future `MigrationTestHelper` test calls `assertConstraints` on the migrated database. A migration that rebuilds a table must recreate its triggers, or that call fails.

**Alternatives:** dropping and re-creating the tables with `CHECK` clauses in `onCreate`. It reproduces the §5 DDL literally, but it duplicates every column definition outside Room and breaks silently when an entity changes.

### D4. Indices of the Room entities; search and filter in memory
- **Indices:** the indices are the plain ones of the entities (§8): `type`, `name`, `updated_at`. SQLite scans an ascending index backwards for `ORDER BY updated_at DESC`, and `COLLATE NOCASE` would not help, because search does not use SQL. §5 of the database document is corrected to match.
- **Search and filter:** one observed query returns every summary, ordered by `updated_at DESC`, with `username`, `card_last4` and `security` from `LEFT JOIN`s. The query and the type filter are combined in Kotlin:
  - the type filter compares `EntryType`;
  - the search normalizes the query, the name and, for Logins, the username the same way: `Normalizer.normalize(text, NFD)`, combining marks (`\p{Mn}`) removed, then `lowercase(Locale.ROOT)`. It then checks containment, so "nandu" finds "Ñandú" and "CAFE" finds "Café". The normalized names are computed once per emitted list, not on every keystroke.
- **Why not SQL:**
  - SQLite `LIKE` is case-insensitive only for ASCII and never ignores accents, so "nandu" would not find "Ñandú", and Spanish is the primary language;
  - in-memory matching treats `%` and `_` literally with no escaping;
  - RNF-19 is checked with 1,000 entries by an instrumented test.
- **Alternative:** a normalized search column. It needs another column kept in sync on every write, for no gain at this size.

### D5. Write path
`create(draft)` runs these steps:
1. Validates the draft (D7). On errors it returns `Failure(Validation(report))`.
2. Generates the id: a UUID v4 from `UUID.randomUUID()`, which uses `SecureRandom`.
3. On the default dispatcher, encrypts each secret: `SecretValue.useChars`, UTF-8 encoding through a `CharsetEncoder` into a `ByteArray` (never a `String`), then `FieldCipher.encrypt(id, column, bytes)`. The plaintext bytes are zeroed in `finally`.
4. On the IO dispatcher, writes `entries` and the detail row in `withTransaction`.

Other rules:
- The name and holder are stored trimmed, and an empty username is stored as `NULL`.
- `card_last4` comes from the normalized number before encryption.
- `created_at` and `updated_at` come from `VaultClock.now()`. They are informational and never used for security.
- `delete(id)` removes the `entries` row; the cascade removes the detail. An unknown id returns `Failure(NotFound)`.
- **Errors:**
  - `SQLiteFullException` maps to `Storage(DISK_FULL)`, on open and on write (this closes the note in `oss-local-database.md` §2.2);
  - other `SQLiteException`s map to `Storage(DATABASE)`;
  - nothing from the exception reaches the error.
- **Testing a full disk:** an instrumented test lowers `PRAGMA max_page_count` until SQLite raises `SQLITE_FULL`. No real full disk is needed.

### D6. Read path without decryption
- `getDetail` reads the entry and its detail row and returns the `EntryDetail` subtype, with `SecretRef`s for the encrypted columns. It never touches a blob.
- `Card.isExpired` is computed with the rule of the spec's "Card expiry year" requirement against the device date.
- `observeSummaries(query)` behaves as follows:
  - it is `state.flatMapLatest`: an empty list while the state is not `Unlocked`;
  - while `Unlocked`, it opens the session storage, maps the Room `Flow` of summaries and filters it (D4);
  - when the state leaves `Unlocked`, `flatMapLatest` cancels the inner flow and its lease is returned.

### D7. Validation
`validate` is pure and non-suspend: it reads only the draft. It implements the §6 table and the expiry rules of the spec delta:
- the card number is normalized by removing spaces and hyphens, then checked for 12 to 19 digits and Luhn;
- the Wi-Fi password accepts 8 to 63 printable ASCII characters, or 64 hexadecimal characters;
- the note limit is 64 KiB of UTF-8, counted without building a `String`.

Secret lengths and checks are read inside `useChars`, so no copy outlives the call.

### D8. Public API
Additive, following the `sdk-api-change` skill:
- `KyuriVault.entries: EntryRepository` with `observeSummaries`, `getDetail`, `validate`, `create`, `delete`;
- the types of `oss-sdk-api.md` §3.5 except `loadForEdit` and `update`, which change 4b adds (members added to an interface that only the SDK implements);
- `VaultError.Validation(report: ValidationReport)`;
- `observeSummaries(query)` returns `Flow<VaultResult<List<EntrySummary>>>` instead of the catalog's `Flow<List<EntrySummary>>` (user decision, 2026-12-10). While the vault is not `Unlocked` it emits `Success(emptyList())`; a failure to open or read the database is `Failure(Storage(...))`, so the Vault screen never shows the empty-vault state for data it could not read. After a failure the flow tries again on the next unlock;
- `ValidationError.InvalidCharacters` is added (user decision, 2026-12-10; D12). A cardholder over 100 characters stays `HolderRequired`, as in the §6 table (user decision);
- `EntrySummary.subtitle` is a typed `EntrySubtitle?` (`Username(value)`, `CardLast4(last4)`, `Network(security)`; `null` for notes and for Logins without a username) instead of the catalog's `String?`. The SDK cannot localize "Abierta" ("Open") or the "•••• " prefix, so the app formats the subtitle, and the card summary can only ever carry the 4 digits (user decision, 2026-12-10);
- `EntrySummary.createdAt`, `updatedAt` and the `EntryDetail` dates use `kotlin.time.Instant`, the type the SDK already uses internally;
- `EntryDraft` subtypes are regular classes (`engineering-standards-alignment` D10): `close()` closes their secrets, and `toString()` prints no secret.

### D9. App structure
- **Navigation:** new keys `EntryCreate` and `EntryDetail(id: String)` under the `VAULT` top level. An entry id is not a secret. A lock replaces the stack, as today, so the forms are discarded by construction.
- **Vault screen:** `VaultViewModel` combines a `MutableStateFlow<EntryQuery>` with `entries.observeSummaries`. The type filter is a single-choice row of Tile chips (Figma node `36:1263`): "Todos" maps to `type = null`, and "Usuario", "Tarjeta", "Red" and "Nota" map to `LOGIN`, `CARD`, `WIFI` and `NOTE`. Each chip is a selectable node with a 48 dp touch target. The row is hidden while the vault is empty. The no-results state offers "Limpiar filtros" ("Clear filters"), built with the existing styles because Figma has no frame for it. The second line of an item is the formatted subtitle, or "Modificado <fecha>" in the device's date format when the subtitle is `null`. The search text is a plain field in `SavedStateHandle`, because it is not a secret. A lock clears it, because the entry is removed from the stack.
- **Register screen:** `EntryFormViewModel` holds the non-secret fields as UI state.
  - Each secret field is a `TextFieldState` owned by the ViewModel, never saveable, shown with Material 3 `OutlinedSecureTextField`: password keyboard, no autocorrect, no suggestions.
  - On every change the ViewModel builds a temporary draft. The secrets are copied into `SecretValue`s from the field's characters, without `toString`. It calls `entries.validate` and closes the draft in `finally`.
  - On Save it builds the draft, calls `create`, closes the draft and clears the secret fields.
  - `onCleared` and a type change clear the secret fields.
  - **Typing obfuscation (user decision, 2026-12-11):** the secret fields show the last typed character briefly (`TextObfuscationMode.RevealLastTyped`) only while the system setting "Mostrar contraseñas" ("Show passwords", `Settings.System.TEXT_SHOW_PASSWORD`) is on; otherwise they are fully hidden. The setting is read in the UI layer, never in the ViewModel, and an unreadable setting counts as off.
  - **Note content field (user decision, 2026-12-11):** `OutlinedSecureTextField` is single-line, so the note content is a multi-line field whose text is visible while typing; `FLAG_SECURE` keeps it out of screenshots and recordings. It keeps the H22 handling of the other secrets: a ViewModel-owned `TextFieldState`, copied to a `CharArray` without `String`, cleared on save, discard, lock and in `onCleared`. Autocorrect and suggestions are off, and the keyboard must not learn its content (`IME_FLAG_NO_PERSONALIZED_LEARNING`); see "Keyboard learning" below.
  - **Keyboard learning (user decision, 2026-12-11):** the password, card number and CVV fields rely on their password input types, which keyboards do not learn from; that is accepted. The note field is a normal text field and needs the explicit flag. Mechanism (review 4.7): Compose 1.12 never sets `IME_FLAG_NO_PERSONALIZED_LEARNING` and `KeyboardOptions` has no option for it, so a shared composable `NoPersonalizedLearning` (`app/ui`) built on `InterceptPlatformTextInput` wraps the input request and adds the flag to the `EditorInfo` after the default `createInputConnection`. It is applied to every secret field and the note field; the note field then uses `KeyboardType.Text` with autocorrect off and no capitalization, instead of the password type.
- **Detail screen:** `EntryDetailViewModel` loads `getDetail`. `NotFound` goes back to the list. Delete asks in a dialog, calls `delete`, then goes back.
  - A note shows a "Contenido" ("Content") row with the same fixed mask as the other secrets; the content is not loaded (change 4b adds reveal only).
  - A failed read shows "No se pudo leer el registro" with "Reintentar"; a failed delete keeps the entry and shows an error (user decision, 2026-12-11; scenarios in the spec).
  - **Future improvement (not in 4a):** an expired-card indicator in the detail, from `Card.isExpired`, which the SDK already computes.
- **Deviations from Figma (accepted by the user, 2026-12-11).** Each one keeps text contrast at 4.5:1 or more (or follows a platform convention):
  - Vault: the selected filter chip uses black text on green (11.93:1) instead of white (1.7:1); the search placeholder uses `KyuriColors.HintText` `#757575` (4.61:1) instead of `#9D9D9D` (2.7:1); the title uses the existing `ScreenTitle` style (22 sp, not 24 sp); the floating create button is hidden on an empty vault, where "Agregar registro" replaces it.
  - Register: "Guardar" and the selected type and security tiles use black text on green; the footer uses `SecondaryText` instead of `#808080`; the note counter over the limit turns bold instead of red; labels are Material floating labels inside the field, which TalkBack reads with no extra work; there is no show/hide eye (change 4b).
  - Detail: the delete action uses the new `KyuriColors.DeleteOutline` `#2F7A2A` (4.81:1); field labels use `SecondaryText` instead of `#9D9D9D`, which fails on `KeyGrey`.
- **"Entrada eliminada" ("Entry deleted"):** a singleton `UserMessages` holder that the Vault screen consumes once. Navigation 3 has no result API, and the notice must survive the pop.
- **Hilt:** `VaultModule` provides `EntryRepository` from `KyuriVault.entries`.
- **Reference:** Figma pages "Bóveda", "Registro" and "Detalle", with the node map and token mapping in `figma-notes.md` (task 4.1). The bottom bar waits for change 4c.

### D10. Smoke test extension
After the unlock step, the smoke test:
1. taps create;
2. picks Login, types a name and a password through tagged fields, and saves;
3. waits for the list item tagged with the name;
4. opens it, and checks that the detail shows the name and that no node contains the password text.

New test tags are exposed as resource ids in `qa` only, as today.

### D11. Dependency verification
- `gradle/verification-metadata.xml` is generated with `./gradlew --write-verification-metadata sha256 help` plus the full CI task set, so every configuration resolves. Plugins are included.
- Signature verification is off; checksums only. Many Android artifacts are not signed, and a partial keyring adds noise without adding trust.
- CI needs no change: Gradle verifies on every resolution.
- The file is regenerated only by a person, never by a workflow: regenerating the checksums without looking would accept whatever the build downloaded and cancel the protection. Dependabot pull requests therefore fail until someone reviews the update and regenerates the file on that branch.
- **CI message:** a step that runs only on failure looks for Gradle's "Dependency verification failed" text in the build log. When it finds it, it prints:
  - the exact command, `./gradlew --write-verification-metadata sha256 <the same tasks as CI>`;
  - what to review before committing: that every new or changed artifact is the one the pull request intends (group, name, version), that it comes from the expected repository, and the checksum diff of `gradle/verification-metadata.xml`;
  - the link to the procedure in `CONTRIBUTING.md`.
- **Procedure:** `CONTRIBUTING.md` holds the full procedure, and `oss-tech-stack.md` points to it.

### D12. Text encoding without replacement
A malformed UTF-16 string (an unpaired surrogate, which only arrives by pasting broken text) must never be stored changed.

- **Validation:** `validate` checks every text field of the draft, secret or not (name, username, holder, expiry, title, password, card number, CVV, Wi-Fi password, note content). A field with an unpaired surrogate gets `InvalidCharacters` on that field. Secrets are checked inside `useChars`.
- **Encoding:** `encodeUtf8` uses a `CharsetEncoder` with `CodingErrorAction.REPORT`, never `REPLACE`. A coding error is unreachable after validation; if it happens anyway, it fails the write with `Failure(Validation)` for that field, and the partial output buffer is zeroed.
- **Decoding:** an internal `decodeUtf8` with `CodingErrorAction.REPORT` returns a `CharArray` and zeroes its intermediate buffers on every path. No production path decrypts in 4a; it is used by the tests now and by reveal and edit in change 4b. A blob that does not decode is a typed storage error (`Storage(DATABASE)`), never text with `?` or U+FFFD.
- **Errors:** they carry only the field. Neither the content nor the position of the bad character goes into an error, a message or a `toString`.
- **App:** the field shows "Contiene caracteres no válidos. Vuelve a escribirlo en lugar de pegarlo." ("Contains invalid characters. Type it again instead of pasting it.").

## Risks / Trade-offs

- [KSP-generated Room classes are public and enter the ABI dump] → task 1.2 checks `vault-sdk.api` and excludes `internal` packages from the dump if needed.
- [Room ships consumer rules that keep too much, or R8 strips generated code] → the minified `:vault-sdk-r8test` and the app smoke test both open the database. `r8-analyzer` reviews the merged rules.
- [Triggers drift from future table rebuilds] → the schema test enumerates the expected triggers; every migration test reuses it.
- [A long-running query delays the close after lock] → the session job is cancelled first, so Room queries stop at their next suspension point. The key lives at most until then, still only in memory.
- [The in-memory filter falls behind RNF-19 on slow devices] → instrumented timing test with 1,000 entries on both CI API levels, plus a fallback note (SQL prefilter by type) if it fails.
- [Validation on every keystroke copies secret characters] → each copy is a `SecretValue` closed in `finally`. The text field already holds the same characters. Accepted under H22.
- [Dependency verification slows Dependabot] → manual regeneration after review, with the CI message and the `CONTRIBUTING.md` procedure; accepted.
- [The close deadline zeroes the key while a hung operation still holds a connection] → the connection was keyed at open, the pool refuses new connections, and the operation's result is `Failure(Locked)`. A test with an operation that ignores cancellation proves it.
- [Unicode normalization cost on large lists] → normalized names are cached per emission and covered by the RNF-19 timing test.

## Migration Plan

Not applicable: no database exists on any device yet, and schema version 1 is the first one. Rollback is reverting the change; a vault created with it keeps working, because its database is only created when the first entry is saved.

## Open Questions

- The exact Material 3 component for the secure field (`OutlinedSecureTextField` availability in the BOM in use) is confirmed in task 1.1; if it is missing, a `BasicSecureTextField` with the app's own decoration is used, with the same behavior.
