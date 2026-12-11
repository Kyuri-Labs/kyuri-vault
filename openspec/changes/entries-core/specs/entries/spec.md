## MODIFIED Requirements

### Requirement: Search and filter
The SDK SHALL search entries by name, and by username for Logins, ignoring case and diacritics, and SHALL filter by type, combinable with the search; it MUST NOT decrypt or search inside secrets. (RF-11, RF-12, HU-13)

#### Scenario: Search by username
- **WHEN** the user types part of a Login's username in any case
- **THEN** that Login appears in the results

#### Scenario: No results
- **WHEN** no entry matches
- **THEN** the app shows "Sin resultados para …" ("No results for …")

#### Scenario: LIKE wildcards
- **WHEN** the search text contains `%` or `_`
- **THEN** they are matched literally

#### Scenario: Diacritics ignored
- **WHEN** the user searches "nandu" and an entry is named "Ñandú"
- **THEN** that entry appears in the results

#### Scenario: Case and accent ignored together
- **WHEN** the user searches "CAFE" and an entry is named "Café"
- **THEN** that entry appears in the results

### Requirement: Vault list
The SDK SHALL list all entries from most recently modified to oldest, showing name, type and a non-secret subtitle (username, `•••• 1234`, network security, or none for notes). It SHALL NOT decrypt any secret and SHALL respond in under 100 ms with 1,000 entries. The list SHALL be observable. While the vault is not `Unlocked`, the observed list SHALL be empty and the SDK SHALL NOT read the database for it; after unlocking, the list SHALL be emitted again. (RF-10, HU-12, RNF-19; review H09)

#### Scenario: Ordering
- **WHEN** an entry is edited
- **THEN** it moves to the top of the list

#### Scenario: Empty vault
- **WHEN** the vault has no entries
- **THEN** the app shows an empty state with a button to create the first entry

#### Scenario: Note content never listed
- **WHEN** a note is in the list
- **THEN** only its title is shown

#### Scenario: Lock while observing
- **WHEN** the vault locks while the app observes the list
- **THEN** the observer receives an empty list, no error is raised and the database is not read until the next unlock

#### Scenario: Unlock while observing
- **WHEN** the vault is unlocked again while the same observer is still active
- **THEN** the observer receives the current list

#### Scenario: Login subtitle
- **WHEN** a Login with a username is listed
- **THEN** its second line shows the username, and a Login without a username shows "Modificado <fecha>" ("Modified <date>") instead

#### Scenario: Card subtitle
- **WHEN** a Card is listed
- **THEN** its second line shows "•••• " and the last 4 digits, and the summary the SDK returns holds only those 4 digits of the number

#### Scenario: Wi-Fi subtitle
- **WHEN** a Wi-Fi network is listed
- **THEN** its second line shows its security: "WPA3", "WPA2", "WEP" or "Abierta" ("Open")

#### Scenario: Note subtitle
- **WHEN** a secure note is listed
- **THEN** its second line always shows "Modificado <fecha>" ("Modified <date>") and never any part of its content

#### Scenario: Local date format
- **WHEN** a modification date is shown in the list
- **THEN** it uses the device's locale date format

#### Scenario: Subtitle not searched
- **WHEN** the search text matches only a card's last 4 digits or a network's security
- **THEN** that entry is not a result, since only the name and a Login's username are searched

## ADDED Requirements

### Requirement: Database tied to the unlocked session
The SDK SHALL open the encrypted database only while the vault is `Unlocked`, with keys derived from the Vault Key. Entry operations called while the vault is not `Unlocked` SHALL return `Failure(Locked)` without opening the database. (RF-05, RF-08, RNF-01, RNF-04)

#### Scenario: Operation while locked
- **WHEN** `create`, `getDetail` or `delete` is called while the state is `Locked`
- **THEN** it returns `Failure(Locked)` and the database file is not opened

#### Scenario: First use after creating the vault
- **WHEN** the first entry is saved right after creating the vault
- **THEN** the database file is created encrypted, and reading its first bytes shows no SQLite header

### Requirement: Database closed on lock
On lock the state SHALL become `Locked` at once and new entry operations SHALL be rejected with `Failure(Locked)`. Running operations SHALL be cancelled and return `Failure(Locked)`, leaving no partial entry. The SDK SHALL then close the database and zero its key; if an operation does not end within a bounded close deadline, the SDK SHALL close and zero at the deadline anyway. (RF-05, RF-06, RNF-04; review H15)

#### Scenario: Lock closes the database
- **WHEN** the vault locks with the database open and no operation running
- **THEN** the state is `Locked` at once, and the database is closed and its key zeroed

#### Scenario: New operation during the close
- **WHEN** `create` is called after the lock and before the database has finished closing
- **THEN** it returns `Failure(Locked)` and does not touch the database

#### Scenario: Lock during a write
- **WHEN** the vault locks while `create` is running
- **THEN** `create` returns `Failure(Locked)`, and the entry is either stored whole, if its commit had finished before the lock, or absent

#### Scenario: Hung operation
- **WHEN** the vault locks while an operation is blocked and ignores cancellation
- **THEN** the database is closed and its key zeroed when the close deadline passes, the operation returns `Failure(Locked)` when it unblocks, and no uncommitted change of it is stored

#### Scenario: Wipe with the database recently open
- **WHEN** the vault is wiped or reset right after a lock that closed an open database
- **THEN** the files are deleted only after the database is closed, and no database file is left

### Requirement: Storage failures
Entry operations SHALL report storage problems as typed errors without details: a full disk as `Storage(DISK_FULL)`, any other database error as `Storage(DATABASE)`. A failed write SHALL leave the database as it was before the call. (RF-08, RF-17, RNF-08)

#### Scenario: Disk full on save
- **WHEN** the disk fills up while an entry is saved
- **THEN** `create` returns `Failure(Storage(DISK_FULL))` and no row of that entry exists

#### Scenario: Disk full on open
- **WHEN** the database cannot be opened because the disk is full
- **THEN** the operation returns `Failure(Storage(DISK_FULL))` and the vault stays `Unlocked`

#### Scenario: Error carries no details
- **WHEN** any storage error is returned
- **THEN** it holds no path, SQL text or field value

### Requirement: List read failures
The observed list SHALL report a failure to open or read the database as a typed `Storage` error, never as an empty list, and SHALL try again after the next unlock. A locked vault SHALL still be an empty list, not an error. (RF-10, HU-12, RNF-19)

#### Scenario: Read failure is not an empty vault
- **WHEN** the database cannot be opened or read while the app observes the list
- **THEN** the observer receives `Failure(Storage(...))` instead of an empty list, and the app shows "No se pudo leer la bóveda" ("The vault could not be read") instead of the empty-vault state

#### Scenario: Locked is not an error
- **WHEN** the vault locks while the list is observed
- **THEN** the observer receives an empty list as a success, not a failure

### Requirement: Text encoding
Every text field of a draft, secret or not, SHALL be stored exactly as typed or not at all. A field holding malformed UTF-16 (an unpaired surrogate) SHALL fail validation with `InvalidCharacters` on that field, and nothing SHALL be stored. Encoding and decoding SHALL report malformed input instead of replacing it. Errors SHALL name only the field, never its content or the position. (RF-09, RNF-01, RNF-08)

#### Scenario: Unpaired surrogate in a password
- **WHEN** a Login password contains an unpaired surrogate
- **THEN** the report contains `InvalidCharacters` on `PASSWORD`, `canSave` is false, `create` stores nothing, and the app shows "Contiene caracteres no válidos. Vuelve a escribirlo en lugar de pegarlo." ("Contains invalid characters. Type it again instead of pasting it.")

#### Scenario: Unpaired surrogate in a name
- **WHEN** an entry name contains an unpaired surrogate
- **THEN** the report contains `InvalidCharacters` on `NAME` and nothing is stored

#### Scenario: Characters outside the BMP
- **WHEN** a name, a username, a password and a note contain emoji and other valid characters outside the BMP
- **THEN** they are stored, and the name and username read back and the secrets decrypt and decode identical to what was typed

#### Scenario: Blob that does not decode
- **WHEN** a decrypted secret is not valid UTF-8
- **THEN** reading it returns a typed storage error and never text with replacement characters

#### Scenario: Error without content
- **WHEN** an `InvalidCharacters` error is reported
- **THEN** it holds only the field, and neither its `toString` nor any message holds the content or the position of the bad character

### Requirement: Card expiry year
The SDK SHALL accept expiry `MM/AA` as the year `20AA` and `MM/AAAA` only for years 2000 to 2099. Any other year SHALL be `ExpiryInvalid`. A card is expired from the first day of the month after its expiry month, measured with the device date. (RF-09, HU-09)

#### Scenario: Two-digit year
- **WHEN** the expiry is `07/29`
- **THEN** the stored expiry is month 7 of 2029

#### Scenario: Year out of range
- **WHEN** the expiry is `07/1999` or `07/2100`
- **THEN** the report contains `ExpiryInvalid`

#### Scenario: Expiry month still valid
- **WHEN** a card expiring in the current month is validated
- **THEN** the report has no `CardExpired` warning

#### Scenario: Month after expiry
- **WHEN** a card expired in the previous month is validated
- **THEN** the report has the `CardExpired` warning and `canSave` is true

### Requirement: Database constraints of schema version 1
Schema version 1 SHALL enforce in the database the type, name length, expiry ranges, `card_last4` format, Wi-Fi password presence and cascade rules of section 5 of the database document, so a row that breaks them is rejected even if validation were skipped. (RNF-01, RNF-17)

#### Scenario: Invalid row rejected
- **WHEN** a row with an empty name, an expiry month of 13 or an `OPEN` network with a password is written directly to the database
- **THEN** the write fails and nothing is stored

#### Scenario: Cascade
- **WHEN** a row of `entries` is deleted
- **THEN** its detail row is deleted too

#### Scenario: Exported schema
- **WHEN** the build exports the database schema
- **THEN** version 1 is committed to the repository and a test checks that a freshly created database matches it

#### Scenario: Constraints present after creation
- **WHEN** a database is freshly created
- **THEN** a test finds every expected constraint in the database itself, since the exported schema does not record them

#### Scenario: Constraints present after a migration
- **WHEN** any future migration test migrates a database to the new version
- **THEN** the same check finds every expected constraint of the new version

### Requirement: Vault screen
The Vault screen SHALL show the observed list, a search box, a single-choice type filter that combines with the search, an empty state with a create button, a no-results state with an option to clear the search and the filter, a create button and the lock button. Tapping an entry SHALL open its detail. (RF-10, RF-11, RF-12, HU-12, HU-13, RNF-21)

#### Scenario: Entry opens the detail
- **WHEN** the user taps an entry of the list
- **THEN** the Detail screen of that entry is shown

#### Scenario: Filter and search combined
- **WHEN** the type filter is Login and the search text matches a Card and a Login
- **THEN** only the Login is listed

#### Scenario: Empty vault versus no results
- **WHEN** the vault has entries but none matches the search
- **THEN** the screen shows "Sin resultados para …" ("No results for …"), not the empty-vault state

#### Scenario: Filter options and default
- **WHEN** the Vault screen opens with entries
- **THEN** the filter row under the search box offers "Todos" ("All"), "Usuario" ("Login"), "Tarjeta" ("Card"), "Red" ("Network") and "Nota" ("Note"), with "Todos" selected

#### Scenario: Single selection
- **WHEN** the user selects "Tarjeta" while "Usuario" is selected
- **THEN** only "Tarjeta" is selected and only Cards are listed

#### Scenario: Filter hidden on an empty vault
- **WHEN** the vault has no entries
- **THEN** the filter row is not shown and the empty-vault state is shown

#### Scenario: No results with the filter
- **WHEN** the selected type and the search text match no entry
- **THEN** the screen shows "Sin resultados" ("No results") with a "Limpiar filtros" ("Clear filters") action that resets the type to "Todos" and clears the search

#### Scenario: Filter accessibility
- **WHEN** TalkBack focuses a filter chip
- **THEN** it is announced as a selectable item with its selected state, and its touch target is at least 48 dp even though the chip is drawn 35 dp high

#### Scenario: Vault cannot be read
- **WHEN** the observed list reports a storage error
- **THEN** the screen shows "No se pudo leer la bóveda" ("The vault could not be read"), not the empty-vault state and not its create button, and keeps the lock button

#### Scenario: Search text is not a secret
- **WHEN** the search text is restored after the app was in background without locking
- **THEN** the same search is shown, and after a lock the search is cleared

### Requirement: Register screens
The Register screen SHALL offer the four entry types with a type selector that keeps the name or title when the type changes, show validation errors next to each field and warnings without blocking, keep Save disabled while there are errors, and ask for confirmation before leaving with unsaved changes. (RF-08, RF-09, HU-08 to HU-11)

#### Scenario: Type change keeps the name
- **WHEN** the user types a name in a Login form and switches to Card
- **THEN** the Card form shows that name and the Login secret fields are cleared

#### Scenario: Save disabled while invalid
- **WHEN** a Card form has a card number that fails Luhn
- **THEN** the field shows "Número de tarjeta inválido" ("Invalid card number") and Save is disabled

#### Scenario: Leaving with unsaved changes
- **WHEN** the user presses back on a form with typed values
- **THEN** a dialog asks for confirmation, and cancelling keeps the form as it was

#### Scenario: Open network hides the password
- **WHEN** the Wi-Fi security is "Abierta" ("Open")
- **THEN** the password field is not shown

#### Scenario: Note size counter
- **WHEN** the user types in a secure note
- **THEN** the screen shows the current size against the 64 KiB limit

#### Scenario: Saved entry
- **WHEN** a valid entry is saved
- **THEN** the app returns to the Vault screen and the new entry is first in the list

### Requirement: Detail screen
The Detail screen SHALL show the non-secret fields, every secret masked with no reveal, copy or edit control, the last modification date, and a delete action with a confirmation dialog that names the entry. (RF-13, RF-17, HU-14, HU-18, RNF-05)

#### Scenario: Login detail
- **WHEN** a Login is opened
- **THEN** its name and username are shown, and its password is masked and announced by TalkBack as "oculto" ("hidden")

#### Scenario: Note detail
- **WHEN** a secure note is opened
- **THEN** its title and modification date are shown, and a "Contenido" ("Content") row shows the same fixed mask as the other secrets, announced by TalkBack as "oculto" ("hidden"); the content is neither loaded nor decrypted

#### Scenario: Entry deleted elsewhere
- **WHEN** the entry no longer exists when the Detail screen loads
- **THEN** the app returns to the Vault screen without an error dialog

#### Scenario: Entry cannot be read
- **WHEN** `getDetail` fails with a `Storage` or integrity error
- **THEN** the Detail screen shows "No se pudo leer el registro" ("The entry could not be read") with a "Reintentar" ("Retry") button that loads it again, and shows no field of the entry

#### Scenario: Deletion confirmed
- **WHEN** the user confirms the deletion dialog
- **THEN** the app returns to the Vault screen and shows "Entrada eliminada" ("Entry deleted")

#### Scenario: Deletion fails
- **WHEN** the user confirms the deletion dialog and `delete` fails with a `Storage` error
- **THEN** the Detail screen stays open with the entry, shows "No se pudo eliminar el registro. Inténtalo de nuevo." ("The entry could not be deleted. Try again."), posts no "Entrada eliminada" notice and lets the user try again

### Requirement: Forms discarded on lock
When the vault locks, the app SHALL discard every open Register form, clear its secret fields and show the unlock screen; after unlocking it SHALL show the Vault screen, never the discarded form. (RF-05, RF-14, HU-06, RNF-04)

#### Scenario: Lock while registering
- **WHEN** the vault locks while a Login form with a typed password is open
- **THEN** the password field is cleared, the form is removed from the back stack and the unlock screen is shown

#### Scenario: Unlock after a discarded form
- **WHEN** the user unlocks after that lock
- **THEN** the Vault screen is shown and no field of the discarded form is restored
