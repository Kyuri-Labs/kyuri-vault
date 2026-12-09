# backup-and-wipe Specification

## Purpose
Export and import an encrypted `.kvault` backup protected by its own long password, and wipe the whole vault. Covers HU-22 to HU-24; RF-25, RF-26, RF-27; RNF-06. API: `BackupManager`, `VaultWiper` (docs/architecture/oss-sdk-api.md, section 3.9).

## Requirements

### Requirement: Encrypted export
After an `EXPORT_BACKUP` re-authentication, the SDK SHALL export the vault to a location chosen with the system picker (SAF), encrypted with a key derived with Argon2id (`exportKdf`, more expensive than the PIN KDF) from an export password of at least 12 characters that is never the PIN. The file `kyuri-vault-AAAAMMDD.kvault` (`YYYYMMDD`) SHALL contain a header with version and KDF parameters and only encrypted entries. (RF-25, HU-22)

#### Scenario: Short password
- **WHEN** the export password has fewer than 12 characters
- **THEN** `validateExportPassword` returns `TOO_SHORT` and nothing is exported

#### Scenario: Confirmation mismatch
- **WHEN** the confirmation differs from the export password
- **THEN** it returns `MISMATCH`

#### Scenario: No plaintext in the file
- **WHEN** a known name and password are searched in the exported bytes
- **THEN** they do not appear

#### Scenario: Failed export
- **WHEN** writing fails midway
- **THEN** no partial file is left at the destination

### Requirement: Verified import
The SDK SHALL decrypt and verify the whole backup before touching the vault, show the number of entries, and on confirmation add them in a single transaction, assigning new IDs on collisions. If the import is cancelled or the vault locks before the transaction commits, the vault SHALL be unchanged. (RF-26, HU-23; review H21)

#### Scenario: Preview
- **WHEN** a valid file and its correct password are provided
- **THEN** `inspect` returns a `BackupPreview` with the entry count and the vault is unchanged

#### Scenario: Wrong password
- **WHEN** the password is wrong
- **THEN** `inspect` returns `BackupWrongPassword` and the vault is unchanged

#### Scenario: Tampered file
- **WHEN** any byte of the file was altered
- **THEN** `inspect` returns `BackupCorrupted` and the vault is unchanged

#### Scenario: Unknown version
- **WHEN** the file format version is not supported
- **THEN** `inspect` returns `BackupUnsupportedVersion` and the app shows "Versión de copia no compatible" ("Unsupported backup version")

#### Scenario: ID collision
- **WHEN** an imported entry has the same ID as an existing one
- **THEN** it is imported with a new ID and `reassignedIds` counts it

#### Scenario: Cancelled import
- **WHEN** the caller is cancelled while the import transaction is running
- **THEN** the cancellation propagates and no imported entry is in the vault

### Requirement: Only backup channel
The app SHALL declare `allowBackup="false"` and data extraction rules that exclude everything, so the encrypted export is the only way data leaves the device. (RNF-06)

#### Scenario: Auto Backup
- **WHEN** the system runs Auto Backup or device-to-device transfer
- **THEN** no vault file is included

### Requirement: Full vault wipe
After a `WIPE_VAULT` re-authentication and typing the exact phrase `BORRAR`, the SDK SHALL delete the database, `vault.keys` and the Keystore keys, and move the state to `NotCreated`. Once started, the wipe SHALL NOT be cancellable. If it is interrupted by process death, the next start SHALL finish it and reach `NotCreated`. (RF-27, HU-24; review H21)

#### Scenario: Successful wipe
- **WHEN** the user re-authenticates and types `BORRAR`
- **THEN** all vault files and keys are deleted and the app returns to the start of HU-01

#### Scenario: Wrong phrase
- **WHEN** the phrase differs from `BORRAR`
- **THEN** the app keeps the delete button disabled and `wipe` returns `ConfirmationMismatch`

#### Scenario: Caller cancelled during wipe
- **WHEN** the caller is cancelled after the wipe started
- **THEN** the wipe still completes and the state is `NotCreated`

#### Scenario: Process death during wipe
- **WHEN** the process dies after `vault.keys` was deleted but before the database was deleted
- **THEN** the next start deletes the remaining files and the state is `NotCreated`

### Requirement: Interrupted export leaves nothing
If an export fails, is cancelled or the vault locks during it, no file, partial or temporary, SHALL remain at the destination or in the app's storage. (RF-25, HU-22; review H15, H21)

#### Scenario: Cancelled export
- **WHEN** the caller is cancelled while entries are being encrypted
- **THEN** the cancellation propagates, the temporary file is deleted and nothing is left at the destination

#### Scenario: Lock during export
- **WHEN** the vault locks while the export is running
- **THEN** `export` returns `Failure(Locked)` and nothing is left at the destination
