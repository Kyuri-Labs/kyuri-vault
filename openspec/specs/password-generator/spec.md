# password-generator Specification

## Purpose
Generate random passwords and passphrases without bias, estimate their strength and hand them to the clipboard or to a form. Covers HU-19; RF-18, RF-19, RF-19a, RF-20, RF-21. API: `PasswordGenerator`, `SecureClipboard.copyGenerated` (docs/architecture/oss-sdk-api.md, sections 3.6 and 3.7).

## Requirements

### Requirement: Random passwords
The SDK SHALL generate passwords of 8 to 64 characters (20 by default) from the selected sets (uppercase, lowercase, digits, symbols), using `SecureRandom` without modulo bias, and including at least one character of every active set. (RF-19, RF-20, HU-19)

#### Scenario: Every active set present
- **WHEN** a password is generated with all four sets active
- **THEN** it contains at least one uppercase, one lowercase, one digit and one symbol

#### Scenario: No active set
- **WHEN** every set is disabled
- **THEN** `PasswordOptions.isValid` is false and the app disables the generate button

#### Scenario: Length out of range
- **WHEN** the length is below 8 or above 64
- **THEN** `PasswordOptions.isValid` is false

#### Scenario: Unbiased distribution
- **WHEN** a large sample is generated in a statistical test in CI
- **THEN** character frequencies are consistent with a uniform distribution

### Requirement: Wi-Fi compatible passwords
For WPA2/WPA3 networks the generator SHALL cap the length at 63 and use only printable ASCII characters. (HU-19)

#### Scenario: Wi-Fi options
- **WHEN** `PasswordOptions.forWifi` is applied to a length of 64
- **THEN** the generated password has at most 63 printable ASCII characters

### Requirement: Passphrases
The SDK SHALL generate passphrases of 4 to 8 words (5 by default) from the EFF word list, with a chosen separator and options to capitalize and include a number. (RF-21, HU-19)

#### Scenario: Default passphrase
- **WHEN** a passphrase is generated with default options
- **THEN** it has 5 EFF words separated by hyphens and includes a number

#### Scenario: Word count out of range
- **WHEN** 3 or 9 words are requested
- **THEN** the options are rejected

### Requirement: Use of the generated value
From the Generator tab the user SHALL be able to copy the password (clipboard cleared per RF-16) or save it as a new Login with the password filled in. When opened from a form's password field, «Usar esta contraseña» ("Use this password") SHALL return the value to the form as `SecretValue` without saving anything. No history of generated values SHALL be kept. (RF-19, RF-19a, HU-19)

#### Scenario: Return to form
- **WHEN** the Generator was opened from a Login form and the user taps «Usar esta contraseña» ("Use this password")
- **THEN** the form's password field receives the value and nothing is stored in the vault

#### Scenario: No history
- **WHEN** several passwords are generated
- **THEN** none of them is persisted

### Requirement: Strength estimation
The SDK SHALL estimate the strength of a password as `WEAK`, `FAIR`, `STRONG` or `VERY_STRONG` without storing or logging it. (RF-18)

#### Scenario: Short password
- **WHEN** the strength of a short, single-set password is estimated
- **THEN** it is `WEAK`
