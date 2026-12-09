# secrets-and-clipboard Specification

## Purpose
Reveal and copy secrets only after an on-the-spot re-authentication, with automatic masking and clipboard clearing, and handle sensitive values safely in memory and in the UI. Covers HU-16, HU-17; RF-15, RF-16; RNF-04, RNF-05, RNF-08, RNF-09, RNF-21. API: `ReAuthenticator`, `SecretAccess`, `SecureClipboard`, `SecretValue` (docs/architecture/oss-sdk-api.md, sections 3.4 and 3.6).

## Requirements

### Requirement: Single-use re-authentication tokens
`ReAuthenticator` SHALL issue an `AuthToken` after biometrics or PIN, valid only for one purpose, a single use and `authTokenTtl`. PIN re-authentication SHALL count against the same attempt counter as unlocking. (RF-14, RF-15, RF-16)

#### Scenario: Token reused
- **WHEN** an `AuthToken` is used a second time
- **THEN** the operation returns `AuthTokenInvalid`

#### Scenario: Wrong purpose
- **WHEN** a `COPY_SECRET` token is used to reveal a secret
- **THEN** the operation returns `AuthTokenInvalid`

#### Scenario: Expired token
- **WHEN** a token is used after `authTokenTtl`
- **THEN** the operation returns `AuthTokenInvalid`

#### Scenario: Wrong PIN during re-authentication
- **WHEN** a wrong PIN is entered on re-authentication
- **THEN** the shared failure counter increases and lockout rules apply

### Requirement: Reveal a secret
Revealing a secret SHALL require a `REVEAL_SECRET` token obtained at that moment, even with the vault open. The revealed value SHALL close itself after 15 s, when leaving the screen, when the user hides it or when the vault locks, and its buffer SHALL be zeroed. (RF-15, HU-16, RNF-04)

#### Scenario: Successful reveal
- **WHEN** the user authenticates after tapping the eye icon
- **THEN** the secret is shown in monospaced text with a 15 s countdown

#### Scenario: Automatic hide
- **WHEN** 15 s pass
- **THEN** the `RevealedSecret` is closed and its value zeroed

#### Scenario: Authentication cancelled
- **WHEN** the user cancels the authentication
- **THEN** the secret stays masked

#### Scenario: Tampered blob
- **WHEN** the stored blob or its AAD does not verify
- **THEN** `reveal` returns `IntegrityFailure` and no partial plaintext is exposed

### Requirement: Secure copy to clipboard
Copying a non-secret field SHALL NOT require authentication; copying a secret SHALL require a `COPY_SECRET` token. Copied secrets SHALL be flagged as sensitive so Android does not show them in the clipboard preview, and the clipboard SHALL be cleared after the configured timeout (30 s by default) only if it still holds what the SDK copied. (RF-16, HU-17)

#### Scenario: Copy plain field
- **WHEN** the user copies a username
- **THEN** it is copied without authentication and the app shows "Copiado · se borra en 30 s" ("Copied · clears in 30 s")

#### Scenario: Copy secret
- **WHEN** the user copies a password
- **THEN** re-authentication is requested first and the clip is marked sensitive

#### Scenario: Clipboard replaced
- **WHEN** the user copies something else before the timeout ends
- **THEN** the SDK does not clear the clipboard

### Requirement: Sensitive values in memory
Secrets SHALL cross the SDK boundary only as `SecretValue` (a `CharArray` zeroed on close) and MUST NOT be exposed via `toString()` or logs. (RNF-04, RNF-08)

#### Scenario: Safe toString
- **WHEN** a `SecretValue` or `AuthToken` is printed
- **THEN** the output contains no secret content

#### Scenario: Wrap clears source
- **WHEN** `SecretValue.wrap(chars)` is called
- **THEN** the original `chars` array is zeroed

### Requirement: Screen and keyboard protection
The app SHALL set `FLAG_SECURE` on every window, SHALL disable suggestions and personalized learning in secret fields, and SHALL announce masked secrets as "oculto" ("hidden") in TalkBack. (RNF-05, RNF-09, RNF-21)

#### Scenario: Screenshot attempt
- **WHEN** the user tries to take a screenshot
- **THEN** the system blocks it and the recents preview is blank

#### Scenario: TalkBack on masked field
- **WHEN** TalkBack focuses a masked secret
- **THEN** it reads "oculto" ("hidden") and never the characters
