# entries Specification

## Purpose
Create, list, search, filter, view, edit and delete the four entry types (Login, Card, Wi-Fi, Secure note), with domain validation and per-field encryption of secrets. Covers epics E3, E4 and part of E5: HU-08 to HU-15, HU-18; RF-08 to RF-14, RF-17, RF-18; RNF-01, RNF-17, RNF-19. API: `EntryRepository` (docs/architecture/oss-sdk-api.md, section 3.5). Data: docs/architecture/oss-local-database.md, sections 3 to 7.

## Requirements

### Requirement: Entry creation
The SDK SHALL create entries of the four types with the fields of section 4 of the requirements, in a single transaction over `entries` and the detail table, encrypting secret fields with AES-256-GCM, a fresh random IV and AAD `entry_id:column:ver`. The form SHALL allow changing type before saving, keeping the name or title. (RF-08, HU-08 to HU-11, RNF-01)

#### Scenario: Login without username
- **WHEN** a Login with Name and Password and an empty Username is saved
- **THEN** the entry is created and appears first in the list with no subtitle

#### Scenario: Transaction failure
- **WHEN** inserting the detail row fails
- **THEN** no row is left in `entries`

#### Scenario: Secrets encrypted at rest
- **WHEN** an entry is saved
- **THEN** its secret columns hold `ver ‖ IV ‖ ciphertext ‖ tag` blobs and no plaintext secret appears in the database file

### Requirement: Field validation
The SDK SHALL validate every draft with the rules of section 6 of the database document and return a typed `ValidationReport`; errors SHALL block saving and be shown next to the field, while warnings SHALL NOT block it. (RF-09, HU-08 to HU-11)

#### Scenario: Missing required field
- **WHEN** a Login has an empty Name or Password
- **THEN** the report contains `NameRequired` or `PasswordRequired` and `canSave` is false

#### Scenario: Invalid card number
- **WHEN** the card number has fewer than 12 or more than 19 digits, or fails Luhn
- **THEN** the report contains `CardNumberInvalid` and the app shows "Número de tarjeta inválido" ("Invalid card number")

#### Scenario: Invalid expiry
- **WHEN** the expiry is not `MM/AA` or `MM/AAAA` with month 1–12
- **THEN** the report contains `ExpiryInvalid` and the app shows "Fecha inválida" ("Invalid date")

#### Scenario: Expired card
- **WHEN** a valid but past expiry is entered
- **THEN** the report has the `CardExpired` warning, `canSave` is true and the app shows "Tarjeta vencida" ("Expired card")

#### Scenario: Invalid CVV
- **WHEN** the CVV does not have 3 or 4 digits
- **THEN** the report contains `CvvInvalid` and the app shows "CVV inválido" ("Invalid CVV")

#### Scenario: WPA password length
- **WHEN** a WPA2 or WPA3 network has a password shorter than 8 or longer than 63 printable ASCII characters and is not 64 hexadecimal characters
- **THEN** the report contains `WifiPasswordInvalid`

#### Scenario: Open network
- **WHEN** the security is `OPEN`
- **THEN** the password field is hidden and no password is stored

#### Scenario: WEP network
- **WHEN** the security is `WEP`
- **THEN** the report has the `WepObsolete` warning and the entry can be saved

#### Scenario: Note too long
- **WHEN** the note content exceeds 64 KiB in UTF-8
- **THEN** the report contains `ContentTooLong` and the app shows the current size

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

### Requirement: Search and filter
The SDK SHALL search entries by name, and by username for Logins, case-insensitively, and SHALL filter by type, combinable with the search; it MUST NOT decrypt or search inside secrets. (RF-11, RF-12, HU-13)

#### Scenario: Search by username
- **WHEN** the user types part of a Login's username in any case
- **THEN** that Login appears in the results

#### Scenario: No results
- **WHEN** no entry matches
- **THEN** the app shows "Sin resultados para …" ("No results for …")

#### Scenario: LIKE wildcards
- **WHEN** the search text contains `%` or `_`
- **THEN** they are matched literally

### Requirement: Entry detail
The SDK SHALL return the entry detail with non-secret fields as values and secrets as `SecretRef`, together with the last modification date. (RF-13, HU-14)

#### Scenario: Card detail
- **WHEN** a Card is opened
- **THEN** Name, Cardholder, `•••• 1234` and Expiry are visible and the full number and CVV are masked

#### Scenario: Unknown entry
- **WHEN** the requested id does not exist
- **THEN** `getDetail` returns `NotFound`

### Requirement: Entry editing
Editing SHALL require a re-authentication token for `EDIT_ENTRY` to load decrypted secrets; saving SHALL re-encrypt each changed secret with a new IV, update `updated_at` and keep the entry type unchanged. Unsaved changes SHALL be discarded when the vault locks. (RF-14, HU-15)

#### Scenario: Load without token
- **WHEN** `loadForEdit` is called with an expired, used or wrong-purpose token
- **THEN** it returns `AuthTokenInvalid`

#### Scenario: New IV
- **WHEN** a secret is edited and saved
- **THEN** its stored blob uses a different IV from the previous one

#### Scenario: Type change attempt
- **WHEN** an update draft has a different type from the stored entry
- **THEN** the update is rejected and nothing changes

### Requirement: Entry deletion
The SDK SHALL delete an entry and its detail permanently in cascade after the app confirms in a dialog that names the entry. (RF-17, HU-18)

#### Scenario: Confirmed deletion
- **WHEN** the user confirms "¿Eliminar *GitHub*? Esta acción no se puede deshacer." ("Delete *GitHub*? This action cannot be undone.")
- **THEN** the entry and its detail are deleted and the app shows "Entrada eliminada" ("Entry deleted")

#### Scenario: Cancelled deletion
- **WHEN** the user cancels the dialog
- **THEN** nothing changes

### Requirement: Password strength indicator
When creating or editing Login and Wi-Fi entries, the app SHALL show the strength of the password computed by the SDK. (RF-18, HU-08, HU-10)

#### Scenario: Strength shown
- **WHEN** the user types a password in a Login form
- **THEN** a strength bar reflects `generator.strength`

### Requirement: Non-destructive migrations
Database schema changes SHALL ship with a `Migration` and its test; destructive fallback MUST NOT be used. (RNF-17)

#### Scenario: Upgrade keeps data
- **WHEN** a database at version N is migrated to N+1
- **THEN** every entry is still readable
