# secrets-and-clipboard Specification

## Purpose
Reveal and copy secrets only after an on-the-spot re-authentication, with automatic masking and clipboard clearing, and handle sensitive values safely in memory and in the UI. Covers HU-16, HU-17; RF-15, RF-16; RNF-04, RNF-05, RNF-08, RNF-09, RNF-21. API: `ReAuthenticator`, `SecretAccess`, `SecureClipboard`, `SecretValue` (docs/architecture/oss-sdk-api.md, sections 3.4 and 3.6).

## Requirements

### Requirement: Single-use re-authentication tokens
`ReAuthenticator` SHALL issue an `AuthToken` after biometrics or PIN, valid only for one purpose, a single use and `authTokenTtl`. Consuming a token SHALL be atomic, and locking the vault SHALL invalidate every outstanding token. PIN re-authentication SHALL count against the same attempt counter as unlocking. (RF-14, RF-15, RF-16; review H16)

#### Scenario: Token reused
- **WHEN** an `AuthToken` is used a second time
- **THEN** the operation returns `AuthTokenInvalid`

#### Scenario: Concurrent use of one token
- **WHEN** two operations use the same valid token at the same time
- **THEN** exactly one of them proceeds and the other returns `AuthTokenInvalid`

#### Scenario: Wrong purpose
- **WHEN** a `COPY_SECRET` token is used to reveal a secret
- **THEN** the operation returns `AuthTokenInvalid`

#### Scenario: Expired token
- **WHEN** a token is used after `authTokenTtl`
- **THEN** the operation returns `AuthTokenInvalid`

#### Scenario: Token after lock
- **WHEN** a token issued before a lock is used after unlocking again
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
Copying a non-secret field SHALL NOT require authentication; copying a secret SHALL require a `COPY_SECRET` token. Secret and generated clips SHALL be flagged as sensitive so Android does not show them in the copy confirmation. Only the latest SDK copy is tracked: a new copy replaces the previous one and its timer. After the configured timeout (30 s by default), with window focus, the SDK SHALL clear the clip only if it still holds what the SDK copied. (RF-16, HU-17; review H17)

#### Scenario: Copy plain field
- **WHEN** the user copies a username
- **THEN** it is copied without authentication and the app shows "Copiado · se borra en 30 s" ("Copied · clears in 30 s")

#### Scenario: Copy secret
- **WHEN** the user copies a password
- **THEN** re-authentication is requested first and the clip is flagged sensitive

#### Scenario: Timeout with focus
- **WHEN** the clearing timeout ends while the app has focus and the clipboard still holds the SDK's copy
- **THEN** the clipboard is cleared

#### Scenario: Clipboard replaced
- **WHEN** the user copies something else before the timeout ends and the app has focus when it ends
- **THEN** the SDK does not clear the clipboard

#### Scenario: Second copy
- **WHEN** the user copies a second value before the first one's timeout ends
- **THEN** the first timer is cancelled and only the second copy is cleared, at its own timeout

### Requirement: Sensitive values in memory
Secrets SHALL cross the SDK boundary only as `SecretValue` (a `CharArray` zeroed on close) and MUST NOT be exposed via `toString()` or logs. (RNF-04, RNF-08)

#### Scenario: Safe toString
- **WHEN** a `SecretValue`, `AuthToken` or `EntryDraft` is printed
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

### Requirement: Failed re-authentication outcomes
Failed PIN re-authentications SHALL follow the unlock rules even while the vault is open. Reaching the lockout SHALL lock the vault with reason `TOO_MANY_ATTEMPTS`. Reaching the wipe attempt with wipe enabled SHALL wipe the vault and report `VaultWiped`. (RF-04, RF-28, HU-05; review H04)

#### Scenario: Wrong PIN reports both limits
- **WHEN** a wrong PIN is entered on re-authentication with wipe enabled
- **THEN** `WrongPin` reports the attempts left before lockout and before wipe

#### Scenario: Lockout reached during re-authentication
- **WHEN** a wrong PIN on re-authentication reaches the lockout threshold while the vault is `Unlocked`
- **THEN** `withPin` returns `LockedOut` with the remaining wait and the vault locks with reason `TOO_MANY_ATTEMPTS`

#### Scenario: Wipe reached during re-authentication
- **WHEN** wipe after failures is enabled and the 10th consecutive failure happens on re-authentication
- **THEN** `withPin` returns `VaultWiped` and the state becomes `NotCreated`

### Requirement: Clipboard clearing on lock
When the vault locks, the SDK SHALL clear its own clip at once, following the focus rules of "Secure copy to clipboard" and "Clipboard clearing without focus". (RF-05, RF-16; review H17, user decision D1)

#### Scenario: Lock with focus
- **WHEN** the user taps the lock button while the clipboard holds a password the SDK copied 5 s earlier
- **THEN** the clipboard is cleared at once

#### Scenario: Lock with focus after the clip was replaced
- **WHEN** the vault locks while the app has focus and the clipboard holds something the user copied elsewhere
- **THEN** the clipboard is not cleared

### Requirement: Clipboard clearing without focus
Without window focus, Android does not let the app read the clipboard. In that case the SDK SHALL clear without comparing only a sensitive clip whose clearing timer is still running. Outside that window it SHALL NOT clear blindly: it checks again the next time the app has focus. (RF-16; review H17)

#### Scenario: Timeout in background
- **WHEN** a sensitive clip's timeout ends while the app is in background and its process is running
- **THEN** the clipboard is cleared without reading it

#### Scenario: Lock in background within the copy window
- **WHEN** the vault locks for inactivity in background while a sensitive clip's timer is still running
- **THEN** the clipboard is cleared without reading it

#### Scenario: Lock in background outside the copy window
- **WHEN** the vault locks in background and no SDK clearing timer is running
- **THEN** the SDK does not clear the clipboard

#### Scenario: Non-sensitive clip without focus
- **WHEN** a username clip's timeout ends while the app is in background
- **THEN** it is not cleared then, and is cleared when the app next has focus if it still holds that username

### Requirement: Pending clipboard clearing after process death
A pending clearing SHALL survive process death: on the next launch with focus, a clip still holding the SDK's copy SHALL be cleared. While the process cannot run (frozen or killed) and the app is not reopened, a copied secret stays in the clipboard. This residual risk SHALL be documented in the security documentation. (RF-16; review H17)

#### Scenario: Process death with a pending clip
- **WHEN** the process dies before a copied password's timeout and the user later opens the app
- **THEN** once the app has focus, the clipboard is cleared if it still holds that password

#### Scenario: Frozen process
- **WHEN** the process was frozen in background past a sensitive clip's timeout and the user returns
- **THEN** once the app has focus, the clipboard is cleared if it still holds that clip

### Requirement: Ownership of secret arguments
The SDK SHALL borrow `SecretValue`, `PinInput` and `EntryDraft` arguments and never close them; the caller closes them. `SecretValue.wrap(chars)` consumes and zeroes `chars`. Closing an `EntryDraft` closes the secrets it holds. (RNF-04; review H23, H24)

#### Scenario: Borrowed argument
- **WHEN** the app passes a `SecretValue` to `backup.export` and the call returns
- **THEN** the value is still open and the app is responsible for closing it

#### Scenario: Draft closes its secrets
- **WHEN** the app closes an `EntryDraft` holding a password
- **THEN** the password's `SecretValue` is zeroed

### Requirement: Secret value lifecycle
Closing a `SecretValue` SHALL be idempotent. Reading a closed value SHALL fail as a programming error. Closing while another thread reads SHALL wait for the read to finish, so a reader never sees a partially zeroed value. (RNF-04; review H18)

#### Scenario: Double close
- **WHEN** a `SecretValue` is closed twice
- **THEN** the second close does nothing

#### Scenario: Read after close
- **WHEN** a closed `SecretValue` is read
- **THEN** the read fails with `IllegalStateException` and exposes no characters

#### Scenario: Close during read
- **WHEN** a revealed secret expires while the UI is reading its characters
- **THEN** the read completes with the full value and the buffer is zeroed right after

### Requirement: Typed secrets in text fields
Secrets the user types pass through the platform text field, whose buffer the app cannot zero. This is an accepted, documented limitation; the PIN is not affected because it uses the app's own keypad. The app SHALL:
- use secure text fields;
- copy the characters into a `SecretValue` without building a `String`;
- clear the field after handing the value over and on lock;
- never save typed secrets in instance state.

(RNF-04, RNF-09; review H22)

#### Scenario: Value handed to the SDK
- **WHEN** the user saves an entry with a typed password
- **THEN** the password field is cleared after the `SecretValue` is built

#### Scenario: Lock with a typed secret
- **WHEN** the vault locks while a form holds a typed secret
- **THEN** the field is cleared and the form is discarded

#### Scenario: Process recreation
- **WHEN** the system recreates the activity after process death
- **THEN** no typed secret is restored into any field
