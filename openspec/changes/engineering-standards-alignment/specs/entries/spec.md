## MODIFIED Requirements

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
