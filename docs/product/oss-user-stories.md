# User stories — Kyuri Vault OSS

Document version: 0.2 · Scope: Open Source version for GitHub.

Related documents: [Requirements](oss-requirements.md) · [Traceability](traceability.md) · [Local database](../architecture/oss-local-database.md) · [SDK API](../architecture/oss-sdk-api.md)

> **Normative source.** The OpenSpec specs in [`openspec/specs/`](../../openspec/specs/) are the normative reference for system behavior. These stories give the user's perspective, the delivery order and the SDK/app split; if a story and a spec disagree, the spec wins and the story is corrected. [Traceability](traceability.md) maps each HU to the spec requirements that cover it.

Format: *As a … I want … so that …*, with acceptance criteria in *Given / When / Then*. Each story ends with its split: what `:vault-sdk` does (with the names from the [API](../architecture/oss-sdk-api.md)) and what `:app` does. MoSCoW priority. Estimate in points (1, 2, 3, 5, 8).

UI texts are quoted in Spanish (the app's primary language) followed by their English translation; in the app they are localized string resources (`values/` in Spanish, `values-en/` in English).

## Summary

| Epic | Stories | Priority | Points |
|---|---|---|---|
| E1. Initial setup | HU-01, HU-02 | M | 8 |
| E2. Unlock and session | HU-03 to HU-07 | M | 19 |
| E3. Register entries | HU-08 to HU-11 | M | 16 |
| E4. Browse entries | HU-12 to HU-14 | M/S | 9 |
| E5. Secrets, editing and deletion | HU-15 to HU-18 | M | 16 |
| E6. Password generator | HU-19 | M | 5 |
| E7. Security settings | HU-20, HU-21 | M/S | 8 |
| E8. Backup and full wipe | HU-22 to HU-24 | S | 18 |

Suggested delivery order: E1 → E2 → E3 (Login first) → E4 → E5 → E6 → E7 → E8.

---

## E1. Initial setup

### HU-01 · Create the vault · M · 5 pts
**As a** new user **I want** to create my vault with a 6-digit PIN **so that** only I can open it.

- **Given** I open the app for the first time, **when** I enter a 6-digit PIN on the shuffled numeric keypad and repeat it identically, **then** the vault is created and I move on to the biometrics offer.
- **Given** the PIN is trivial (six equal digits, a sequence such as 123456 or 654321, a repetition such as 121212, or one of the most common ones), **then** I see "PIN muy fácil de adivinar" ("PIN too easy to guess") and must choose another.
- **Given** the repetition does not match, **then** I see the error, the dots are cleared, the keypad is reshuffled and nothing is created.
- **Given** I am about to create it, **then** I see a clear warning that forgetting the PIN, without active biometrics, means losing the vault, and I must accept it.
- Technical notes: the VK is generated, the policy Argon2id parameters are recorded, the Keystore HMAC keys are created and `vault.keys` is written. See RF-01, RNF-02.
- **SDK:** `setup.validatePin` applies the trivial PIN rules; `setup.create` generates the VK, records the policy KDF parameters, creates `kyuri_vault_pin_v1` and `kyuri_vault_attempts_v1`, and writes `vault.keys`. `keypad.newLayout(SHUFFLED)` provides each layout.
- **App:** "Ingresa PIN" ("Enter PIN") and "Confirma PIN" ("Confirm PIN") screens, non-recovery warning with checkbox, error chip "El pin no coincide" ("PIN doesn't match") and new layout after the error.

### HU-02 · Enable biometric unlock · M · 3 pts
**As a** user **I want** to unlock with my fingerprint or face **so that** I don't have to enter the PIN every time.

- **Given** my device has strong biometrics enrolled, **when** I accept enabling it and confirm my fingerprint, **then** the Keystore key is created and the VK is also wrapped with it.
- **Given** my device has no strong biometrics, **then** the option is not offered.
- **Given** I decline it, **then** I can enable it later from Security (HU-21).
- **SDK:** `setup.biometricAvailability`, `settings.biometricEnrollRequest` and `settings.enableBiometric(result, token = null)` create `kyuri_vault_wrap_v1` and wrap the VK.
- **App:** Biometrics offer after creating the vault and `BiometricPrompt` with the received `CryptoObject`.

---

## E2. Unlock and session

### HU-03 · Unlock with biometrics · M · 3 pts
**As a** user **I want** to open the vault with my fingerprint **so that** I get in quickly.

- **Given** biometrics are active, **when** I open the app, **then** the system biometric dialog is shown.
- **Given** the fingerprint is valid, **then** I see the vault list in under 500 ms.
- **Given** I cancel the dialog, **then** I can use the PIN.
- **SDK:** `session.biometricUnlockRequest` and `session.unlockWithBiometric` unwrap the VK and move `state` to `Unlocked`.
- **App:** Launches `BiometricPrompt` on open, fingerprint button on the keypad and fallback to the PIN if cancelled.

### HU-04 · Unlock with PIN · M · 3 pts
**As a** user **I want** to open the vault with my PIN **so that** I can get in even if biometrics fail.

- **Given** the numeric keypad appears, **then** digits 0–9 are in random positions, different on every appearance, and I only see 6 dots that fill as I press.
- **Given** I enter the six digits and tap ✓, **then** the PIN is verified.
- **Given** the PIN is correct, **then** I see the vault list and the attempt counter goes back to 0.
- **Given** it is wrong, **then** I see "PIN incorrecto" ("Wrong PIN") with the attempts left before the wait, the dots are cleared and the keypad is reshuffled.
- **Given** TalkBack is active, **then** the app offers a fixed-layout keypad, because the shuffled layout cannot be explored with the reader and it would read the digits aloud.
- Technical notes: the keypad belongs to the app, the PIN does not go through the system keyboard and the layout is generated by the SDK with `SecureRandom`. See RF-03a, RF-03b, RNF-23.
- **SDK:** `keypad.newLayout` and `PinInput` (no `String`); `session.unlockWithPin` derives the KEK and keeps the counter.
- **App:** Own keypad with keys in the order of `KeypadLayout.digits`, 6 dots, ✓ and delete; requests `FIXED` if TalkBack is active; shows `WrongPin.attemptsBeforeLockout`.

### HU-05 · Lockout after failed attempts · M · 5 pts
**As a** user **I want** repeated attempts to be slowed down **so that** nobody can guess my PIN with the phone in hand.

- **Given** I failed 5 times in a row, **when** I try again, **then** I see a 30 s countdown and cannot enter the PIN.
- **Given** I keep failing after each wait, **then** the wait grows: 1 min, 5 min, 15 min and then 1 h.
- **Given** I close and reopen the app or restart the phone during the wait, **then** the wait is kept.
- (Optional, RF-28) **Given** I enabled "Borrar tras 10 intentos fallidos" ("Wipe after 10 failed attempts"), **when** I reach the 10th consecutive failed attempt, **then** the whole vault is wiped and the app returns to the start of HU-01. When enabling it I see a clear warning of the risk of losing the data.
- Technical notes: the counter and `lockout_remaining_ms` live in `vault.keys`, with a MAC computed with a Keystore key to detect that someone edited them (if it does not match, the maximum wait is applied). The wait is measured with a monotonic clock and persisted as a remaining duration, so a clock change or a reboot never shortens it.
- **SDK:** `AttemptCounter` and `LockoutCalculator` apply `lockoutSchedule` with a monotonic clock and a MAC in `vault.keys`; `UnlockResult.LockedOut` and `VaultWiped`; `lockoutCountdown`.
- **App:** Countdown with the keypad disabled; on `VaultWiped` it navigates to creation.

### HU-06 · Automatic and manual lock · M · 5 pts
**As a** user **I want** the vault to close by itself and to be able to close it myself **so that** it is not left open if I leave the phone.

- **Given** the vault is open, **when** 1 minute passes without interaction, **then** it locks and I return to the unlock screen.
- **Given** the app goes to background longer than the configured time, **when** I come back, **then** I find the vault locked.
- **Given** I tap the lock button at the bottom of the vault, **then** it locks instantly.
- **Given** it locks, **then** the VK and any decrypted secret are erased from memory and unsaved forms are discarded.
- **SDK:** `IdleTimer` and `ProcessLifecycleWatcher` lock according to `AutoLockTimeout`; `session.lock(MANUAL)` zeroes the VK and closes the `RevealedSecret`s.
- **App:** Padlock button at the bottom left of the Vault, `onUserInteraction()` on every touch and form discarding when moving to `Locked`.

### HU-07 · Invalidated biometrics · M · 3 pts
**As a** user **I want** the app not to simply accept a new fingerprint if the phone's fingerprints change **so that** someone who adds their fingerprint cannot get into my vault.

- **Given** a fingerprint was added or removed in the system, **when** I try to unlock with biometrics, **then** the app asks for my PIN with a message that explains why.
- **Given** I enter the correct PIN, **then** I am offered to re-enable biometrics.
- **SDK:** Detects `KeyPermanentlyInvalidatedException`, deletes the biometrics-wrapped VK and exposes `Locked.biometricInvalidated`.
- **App:** Message explaining why the PIN is requested and an offer to re-enable biometrics after unlocking.

---

## E3. Register entries

Common to the four stories:
- The form has a type selector (Login, Card, Wi-Fi, Note) that can be changed before saving. When changing type, the name or title is kept.
- "Guardar" ("Save") stays disabled while there are errors. Errors are shown next to the field.
- On save, the entry appears first in the list and the secrets are encrypted per field.
- Cancelling with unsaved changes asks for confirmation.

### HU-08 · Register a Login · M · 5 pts
**As a** user **I want** to save the name, username and password of an account **so that** I can look them up when I need them.

- **Given** I fill in Name and Password, **when** I save, **then** the entry is created even if Username is empty.
- **Given** I leave Name or Password empty, **then** I cannot save.
- **Given** I type the password, **then** I see its strength and can generate it (HU-19).
- **Given** I saved, **then** I see the name in the list and the username as subtitle.
- **SDK:** `EntryDraft.Login`, `entries.validate` and `entries.create` (encrypts the password per field); `generator.strength` for the indicator.
- **App:** "Nueva credencial" ("New login") form, errors next to the field, strength bar and regenerate icon that opens the Generator.

### HU-09 · Register a Card · M · 5 pts
**As a** user **I want** to save my card details **so that** I have them at hand when paying online.

- **Given** I fill in valid Card name, Cardholder, Number, Expiry and CVV, **when** I save, **then** the entry is created.
- **Given** the number does not have 12 to 19 digits or fails Luhn, **then** I see "Número de tarjeta inválido" ("Invalid card number").
- **Given** I type the number, **then** it is grouped in 4 digits when displayed, but stored without spaces.
- **Given** the expiry is not `MM/AA` with month 1–12, **then** I see "Fecha inválida" ("Invalid date").
- **Given** the card has already expired, **then** I can save it and I see the warning "Tarjeta vencida" ("Expired card").
- **Given** the CVV does not have 3 or 4 digits, **then** I see "CVV inválido" ("Invalid CVV").
- **Given** I saved, **then** I see `•••• 1234` as subtitle in the list.
- **SDK:** `EntryDraft.Card`: Luhn, `MM/AA`, CVV and `CardExpired` warning; stores `card_last4` in plaintext and encrypts number and CVV.
- **App:** "Nueva tarjeta" ("New card") form with the number grouped in 4 when displayed and an expired card warning.

### HU-10 · Register a Wi-Fi network · M · 3 pts
**As a** user **I want** to save a network's name, password and security type **so that** I can share it or reconnect without looking for it.

- **Given** I choose WPA3 or WPA2, **when** the password has between 8 and 63 ASCII characters (or 64 hexadecimal), **then** I can save.
- **Given** I choose "Abierta" ("Open"), **then** the password field is hidden and none is stored.
- **Given** I choose WEP, **then** I see a warning that it is obsolete security, and I can save anyway.
- **Given** I saved, **then** I see the security type as subtitle in the list.
- **SDK:** `EntryDraft.Wifi`: WPA2/WPA3 rules, `OPEN` without password and `WepObsolete` warning.
- **App:** "Nueva red" ("New network") form with a security selector that hides the password on "Abierta" ("Open").

### HU-11 · Register a Secure note · M · 3 pts
**As a** user **I want** to save encrypted free text **so that** I can protect backup codes and other data that do not fit the other types.

- **Given** I fill in Title and Content, **when** I save, **then** the entry is created.
- **Given** the content exceeds 64 KiB, **then** I see a warning with the current size and cannot save.
- **Given** I saved, **then** I only see the title in the list; the content never appears in the list.
- **SDK:** `EntryDraft.Note`: 64 KiB limit (`ContentTooLong`) and encrypted content.
- **App:** "Nueva nota segura" ("New secure note") form with a size counter when the limit is exceeded.

---

## E4. Browse entries

### HU-12 · View the vault list · M · 3 pts
**As a** user **I want** to see all my entries **so that** I can quickly find the one I am looking for.

- **Given** the vault is open, **then** I see the entries from most recently modified to oldest, with initial, name, non-secret subtitle and type.
- **Given** the vault is empty, **then** I see an empty state with a button to create the first entry.
- **Given** I have 1,000 entries, **then** the list loads and scrolls smoothly.
- **SDK:** `entries.observeSummaries()` ordered by `updated_at`, without decrypting.
- **App:** List with `Item`, empty state with create button and lazy list.

### HU-13 · Search and filter · M/S · 3 pts
**As a** user **I want** to search by name and filter by type **so that** I don't have to scroll through the whole list.

- **Given** I type in the search box, **then** the list shows the entries whose name, or username for Logins, contains the text, case-insensitively.
- **Given** there are no results, **then** I see "Sin resultados para …" ("No results for …").
- **Given** I choose a type in the filter (S), **then** I only see entries of that type, combinable with the search.
- Search never decrypts or searches inside secrets.
- **SDK:** `EntryQuery(text, type)` filters by name and username in SQL, without touching secrets.
- **App:** Search box, "Sin resultados para …" ("No results for …") message and type filter.

### HU-14 · View an entry's detail · M · 3 pts
**As a** user **I want** to open an entry **so that** I can see its data.

- **Given** I tap an entry, **then** I see its non-secret fields visible and its secrets masked (`••••••••`).
- **Given** it is a Card, **then** I see Name, Cardholder, `•••• 1234` and Expiry visible; full Number and CVV masked.
- **Given** it is a Note, **then** I see the Title and the content masked.
- **Given** I am on the detail, **then** I see the last modification date.
- **SDK:** `entries.getDetail` returns `EntryDetail` with `SecretRef` instead of values.
- **App:** Detail screens with `Field` fields (visible and masked) and modification date.

---

## E5. Secrets, editing and deletion

### HU-15 · Edit an entry · M · 5 pts
**As a** user **I want** to update an entry's data **so that** I can keep it current when I change a password.

- **Given** I tap the detail's pencil, **when** I re-authenticate, **then** the form opens with all fields loaded, including secrets.
- **Given** I modify and save, **then** I return to the detail, the modification date is updated and the entry moves to the top of the list.
- **Given** I save, **then** each modified secret is re-encrypted with a new IV.
- **Given** the entry is of a type, **then** I cannot change it when editing.
- **Given** the vault locks while I edit, **then** unsaved changes are discarded.
- **SDK:** `reAuth` with `EDIT_ENTRY`, `entries.loadForEdit(id, token)` and `entries.update` (new IV per changed field; the type does not change).
- **App:** Detail pencil, re-authentication, Edit screens and discarding on lock.

### HU-16 · Reveal a secret · M · 5 pts
**As a** user **I want** to see a password, number, CVV or note **so that** I can use it, without someone who picks up my unlocked phone being able to see it.

- **Given** I tap a secret's eye, **then** I am asked for biometrics or PIN at that moment, even if the vault is already open.
- **Given** I authenticate, **then** I see the secret in monospaced text and a 15 s countdown.
- **Given** 15 s pass, I leave the screen or tap the crossed-out eye, **then** the secret is masked again and erased from memory.
- **Given** I cancel authentication, **then** the secret stays masked.
- **SDK:** `reAuth` with `REVEAL_SECRET` and `secrets.reveal(ref, token)`; `RevealedSecret` closes itself after 15 s.
- **App:** Field eye, monospaced text with a countdown to `expiresAt` and `close()` when leaving the screen.

### HU-17 · Copy a field · M · 3 pts
**As a** user **I want** to copy a value to the clipboard **so that** I can paste it in another app without typing it.

- **Given** I copy a non-secret field (username, cardholder), **then** it is copied without asking for authentication.
- **Given** I copy a secret, **then** I am asked to re-authenticate before copying it.
- **Given** I copied, **then** I see "Copiado · se borra en 30 s" ("Copied · clears in 30 s") with a countdown and, after 30 s, the clipboard is emptied if it still contains what I copied.
- **Given** I copied a secret, **then** it is marked as sensitive and Android does not show it in the clipboard preview.
- **SDK:** `clipboard.copyPlain` and `clipboard.copySecret(ref, token)` with `COPY_SECRET`; sensitive flag and scheduled clearing.
- **App:** Copy button and `Timer` notice counting down to `ClipboardTicket.clearsAt`.

### HU-18 · Delete an entry · M · 3 pts
**As a** user **I want** to delete an entry I no longer use **so that** I keep the vault tidy.

- **Given** I tap "Eliminar entrada" ("Delete entry"), **then** I see a dialog "¿Eliminar *GitHub*? Esta acción no se puede deshacer." ("Delete *GitHub*? This action cannot be undone.") with "Cancelar" ("Cancel") and "Eliminar" ("Delete").
- **Given** I confirm, **then** the entry and its detail are deleted and I return to the list with the notice "Entrada eliminada" ("Entry deleted").
- **Given** I cancel, **then** nothing changes.
- **SDK:** `entries.delete(id)` deletes the entry and its detail in cascade.
- **App:** Delete button, dialog that names the entry and "Entrada eliminada" ("Entry deleted") notice.

---

## E6. Password generator

### HU-19 · Generate a strong password · M · 5 pts
**As a** user **I want** to generate random passwords **so that** I don't have to invent or reuse them.

- **Given** I am in the Generator, **when** I adjust the length (8–64, 20 by default) and the character sets, or choose Passphrase (4–8 words), **then** I see a new password with its strength and can regenerate it.
- **Given** I disable all sets, **then** the generate button is disabled.
- **Given** there are active sets, **then** the password has at least one character from each.
- **Given** it is a WPA2/WPA3 network, **then** the maximum length is 63 and only printable ASCII characters are used.
- **Given** I am in the Generator tab, **when** I generate a password, **then** I can copy it (the clipboard is cleared after 30 s) or save it as a new Login with the password already filled in. No history of generated passwords is kept.
- **Given** I am creating or editing a Login or a Wi-Fi network, **when** I tap the regenerate icon of the password field, **then** the Generator opens and «Usar esta contraseña» ("Use this password") returns the value to the form.
- Technical notes: `SecureRandom`, selection without modulo bias; statistical distribution test in CI.
- **SDK:** `generator.generate`, `generatePassphrase`, `strength` and `PasswordOptions.forWifi`; `clipboard.copyGenerated`.
- **App:** Generator tab (Random and Passphrase), Generator screen opened from a form with "Usar esta contraseña" ("Use this password") and passing the value to the form as `SecretValue`.

---

## E7. Security settings

### HU-20 · View the security status · S · 3 pts
**As a** technical user **I want** to see how my vault is protected **so that** I can trust it and understand what it does.

- **Given** I open Security, **then** I see: where the key is (StrongBox or TEE), whether biometrics are active, the auto-lock time, the algorithm and the encryption format version.
- **Given** the device has no StrongBox, **then** I see it stated without it looking like an error.
- **Given** I tap the lock time, **then** I can choose 30 s, 1, 5 or 15 minutes.
- **SDK:** `status.current()` reports `KeyStorage`, cipher, version and KDF; `settings.setAutoLock`.
- **App:** Security screen (Encryption status and Auto-lock), without presenting TEE as an error.

### HU-21 · Change the PIN and biometrics · M · 5 pts
**As a** user **I want** to change my PIN and enable or disable biometrics **so that** I can react if I think someone saw it.

- **Given** I re-authenticate with the current PIN or with biometrics, **when** I enter a new (non-trivial) PIN and repeat it, **then** the PIN changes and the previous one stops working.
- **Given** I change the PIN, **then** entries are not re-encrypted: only the VK is re-wrapped with a new salt, and the operation takes less than 2 s.
- **Given** I forgot the PIN but biometrics are active, **then** I can change it by authenticating with biometrics only.
- **Given** I disable biometrics after authenticating, **then** the Keystore key and its wrapped VK are deleted.
- **Given** I enable them, **then** the HU-02 flow is followed.
- **SDK:** `settings.changePin(new, confirmation, token)` re-wraps the VK; `enableBiometric` and `disableBiometric` with `TOGGLE_BIOMETRIC`.
- **App:** Change PIN row (two-keypad flow), biometrics toggle and prior re-authentication.

---

## E8. Backup and full wipe

### HU-22 · Export an encrypted backup · S · 8 pts
**As a** user **I want** to export my encrypted vault **so that** I don't lose it if I change or lose my phone.

- **Given** I choose to export, **when** I re-authenticate and define an export password of at least 12 characters, different from the PIN, and confirm it, **then** I choose where to save the file with the system picker.
- **Given** it is exported, **then** the `kyuri-vault-AAAAMMDD.kvault` (`YYYYMMDD`) file contains a header with version, KDF parameters and the encrypted entries, and nothing readable in plaintext.
- **Given** the export fails, **then** no partial file is left.
- Technical notes: the backup leaves the device and can be attacked without an attempt limit, so it is protected with a long password and Argon2id with higher parameters than the PIN's, never with the PIN.
- **SDK:** `backup.validateExportPassword` and `backup.export(uri, password, token)` with `EXPORT_BACKUP` and `exportKdf`; never leaves a partial file.
- **App:** Export password fields, system picker (`CreateDocument`) and result.

### HU-23 · Import an encrypted backup · S · 5 pts
**As a** user **I want** to import a backup **so that** I can recover my entries on a new phone.

- **Given** I choose a `.kvault` file and its correct password, **then** I see how many entries it contains before confirming.
- **Given** I confirm, **then** the entries are added to the vault in a single transaction, with new IDs if any collide.
- **Given** the password is wrong or the file was tampered with, **then** I see an error and the vault does not change.
- **Given** the file has an unknown format version, **then** I see "Versión de copia no compatible" ("Unsupported backup version").
- **SDK:** `backup.inspect` decrypts and verifies without touching the vault; `backup.import(preview)` in a transaction.
- **App:** `OpenDocument` picker, password prompt, summary with the number of entries and confirmation.

### HU-24 · Delete the whole vault · S · 5 pts
**As a** user **I want** to delete all my data **so that** I leave the phone clean before selling it.

- **Given** I choose to delete the vault, **when** I re-authenticate and type `BORRAR`, **then** the DB, `vault.keys` and the Keystore key are deleted.
- **Given** it was deleted, **then** the app returns to the start of HU-01.
- **Given** I do not type the exact phrase, **then** the delete button stays disabled.
- **SDK:** `wiper.wipe("BORRAR", token)` with `WIPE_VAULT`; the state moves to `NotCreated`.
- **App:** "Borrar toda la bóveda" ("Delete the whole vault") row, re-authentication, phrase field and button enabled only with the exact phrase.

---

## Definition of done

A story is done when:
- It meets all its acceptance criteria.
- The logic is in `:vault-sdk` and the UI in `:app`, with no UI access to keys or blobs.
- It has unit or instrumented tests for its criteria, and CI passes.
- It writes no secrets to logs (reviewed in the PR).
- It meets accessibility: TalkBack, contrast and touch targets.
- It updates the `docs/architecture/` documentation if the schema or the SDK API changed.
