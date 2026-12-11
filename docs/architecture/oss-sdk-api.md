# `:vault-sdk` public API — Kyuri Vault OSS

Document version: 0.1 · Scope: Open Source version for GitHub.

Related documents: [Requirements](../product/oss-requirements.md) · [User stories](../product/oss-user-stories.md) · [Local database](oss-local-database.md)

## 1. Boundary rules

- `:app` depends only on the public API of `:vault-sdk` (artifact `kyu-vault-sdk`). Everything else is `internal` (RNF-11).
- The SDK is compiled with `explicitApi()`. Operations that can fail return `VaultResult` or their own `sealed` type, never exceptions with internal details (RNF-12). Exceptions are only thrown for programming errors, such as invalid configuration (`IllegalArgumentException` in `SecurityPolicy`), a different `VaultConfig` on a later `create` (`IllegalStateException`) or reading a closed `SecretValue` (`IllegalStateException`). Neither errors nor exceptions carry key material, PIN digits, plaintext, file paths or Keystore aliases; cancellation always propagates.
- The app never receives keys, encrypted blobs, Room entities or the PIN as a `String`. Secrets cross the boundary as `SecretValue` (a `CharArray` that is cleared when closed) and only after a valid re-authentication (`AuthToken`).
- Every security rule is enforced inside the SDK, in a single place, according to `SecurityPolicy` (RNF-13). The app only decides how things look. The app cannot replace the SDK's time source, dispatchers or randomness: they are internal (spec `sdk-boundary`).
- **Threading** (spec `sdk-concurrency`):
  - Every public `suspend` function is main-safe: the SDK moves disk, Keystore, database, KDF and bulk encryption work off the main thread with its own internal dispatchers. The app calls them from the main thread.
  - Public functions that are not `suspend` do no disk, Keystore, database or KDF work.
- **Cancellation:** if the caller's coroutine is cancelled, the `CancellationException` propagates. It is never returned as `VaultResult`, `UnlockResult` or `ReAuthResult`. If the vault locks during an operation, the operation returns `VaultError.Locked`.
- **Ownership of `AutoCloseable` arguments** (`SecretValue`, `PinInput`, `EntryDraft`):
  - the SDK borrows them and never closes them; the caller closes them;
  - only `SecretValue.wrap(chars)` consumes its input;
  - objects the SDK returns (`RevealedSecret`, `BackupPreview`, `PinInput` from `newInput()`, generated `SecretValue`s) are owned by the app.
- **Time:** the SDK enforces every expiry with a monotonic clock. `Instant`s in the API are informational; countdowns use `Duration`s.
- Base package: `com.kyuri.vault` (defined in `oss-tech-stack.md`). The subpackages of section 3 are public; `com.kyuri.vault.internal.*` is not.

## Implementation status

The catalog below is the target API. The versioned dump is `vault-sdk/api/vault-sdk.api`, checked by `./gradlew checkKotlinAbi` and regenerated with `./gradlew updateKotlinAbi`. Status:
- **In code:** the declaration is public and in the dump.
- **Planned:** the declaration is specified but not implemented yet; the change named in "Since" introduced or last changed it in the catalog.

| Declaration | Since | Status | Notes |
|---|---|---|---|
| `KyuriVault` (interface) with `state: StateFlow<VaultState>` | `project-foundation` | In code | No sub-components yet. |
| `KyuriVault.create(context: Context, config: VaultConfig = VaultConfig())` | `project-foundation`, `encryption-and-keys` | In code | Single instance per process; a different `config` throws `IllegalStateException` (programming error). |
| `VaultState.NotCreated` | `project-foundation` | In code | |
| `VaultState.Initializing` | `engineering-standards-alignment` | In code | Initial value until the SDK has inspected the device. |
| `VaultState.Locked(biometricEnabled, biometricInvalidated, lockout)`, `VaultState.Unlocked`, `VaultState.Unrecoverable(reason)`, `Lockout`, `UnrecoverableReason` | `create-and-unlock` | In code | `Lockout.until: Instant?` replaced by `waiting: Boolean`; countdown in `VaultSession.lockoutCountdown`. The biometric fields of `Locked` are always `false` until biometrics arrive, so adding them later does not change the type. |
| `KyuriVault.setup`, `KyuriVault.keypad`, `KyuriVault.session` | `create-and-unlock` | In code | Members added to an interface only the SDK implements. The other sub-components of section 3 are still planned. |
| `VaultSetup` (`validatePin`, `create`, `resetUnrecoverable`) in `com.kyuri.vault.setup` | `create-and-unlock` | In code | `create` records the policy KDF parameters (D15) and returns `WeakPin`, `PinMismatch`, `UnrecoverableNotAcknowledged`, `AlreadyCreated`, `InvalidState`, `InsufficientMemory`, `KeyInvalidated`, `Locked` or `Storage`. `resetUnrecoverable` needs the exact phrase `BORRAR`. `biometricAvailability` is deferred. |
| `PinValidation` (`Valid`, `Incomplete`, `Trivial(reason)`), `TrivialPinReason` | `create-and-unlock` | In code | Reasons: `ALL_SAME`, `SEQUENCE`, `REPETITION`, `COMMON`. |
| `PinKeypad` (`newLayout`, `newInput`), `KeypadMode`, `KeypadLayout` in `com.kyuri.vault.keypad` | `create-and-unlock` | In code | `SHUFFLED` uses `SecureRandom` and Fisher-Yates; `FIXED` is `1 2 3 4 5 6 7 8 9 0`. `KeypadLayout` has an internal constructor. |
| `PinInput` | `create-and-unlock` | In code | `CharArray(pinLength)` zeroed on `clear`/`close`, digits `0..9` only, `append` beyond the length is ignored, thread-safe `close`, `toString()` is `PinInput(***)`. Internal constructor: only `PinKeypad.newInput` builds one. |
| `VaultSession` (`unlockWithPin`, `lock`, `onUserInteraction`, `lockoutCountdown`), `UnlockResult` (`Success`, `WrongPin`, `LockedOut`, `VaultWiped`, `Failure`), `LockReason` in `com.kyuri.vault.session` | `create-and-unlock` | In code | No `UnlockResult.BiometricInvalidated` and no biometric members yet (biometrics are out of this change). `LockReason.TOO_MANY_ATTEMPTS` and `WIPED` are declared; this change does not lock with them. |
| `VaultConfig` (without `clock`) | `engineering-standards-alignment` | In code | `data class`, structural equality; `VaultClock` is internal. |
| `VaultSession.biometricUnlockRequest`, `ReAuthenticator.biometricRequest`, `SecuritySettings.biometricEnrollRequest` as `suspend` | `engineering-standards-alignment` | Planned (biometrics change) | Keystore work off the main thread. |
| `ReAuthResult.LockedOut(remaining)`, `ReAuthResult.WrongPin.attemptsBeforeWipe`, `ReAuthResult.VaultWiped` | `engineering-standards-alignment` | Planned (change 4b) | The `UnlockResult` and `LockReason` counterparts are in code (see above). |
| `PasswordGenerator.generatePassphrase` as `suspend` | `engineering-standards-alignment` | Planned (change 4c) | Word list loaded off the main thread. |
| `KyuriVault.entries`, `EntryRepository` (`observeSummaries`, `getDetail`, `validate`, `create`, `delete`) in `com.kyuri.vault.entries` | `entries-core` | In code (4a) | Members added to an interface only the SDK implements. `observeSummaries` returns `Flow<VaultResult<List<EntrySummary>>>` (user decision, 2026-12-10): `Success(emptyList())` while not `Unlocked`, `Failure(Storage(...))` when the database cannot be opened or read, and a new attempt on the next unlock. |
| `ValidationError.InvalidCharacters` | `entries-core` | In code (4a) | A text field, secret or not, holds an unpaired surrogate (user decision, 2026-12-10). The error names the field only; encoding reports malformed text instead of replacing it. |
| `EntryId`, `EntryType`, `WifiSecurity`, `EntryQuery`, `EntrySummary`, `EntrySubtitle` (`Username`, `CardLast4`, `Network`), `EntryDetail` (`Login`, `Card`, `Wifi`, `Note`), `SecretRef`, `SecretField`, `CardExpiry` | `entries-core` | In code (4a) | Instants are `kotlin.time.Instant`. Each `EntryDetail` subtype carries the common fields (`id`, `name`, `createdAt`, `updatedAt`) and `type` is derived. |
| `EntryDraft` (`Login`, `Card`, `Wifi`, `Note`) as regular classes | `engineering-standards-alignment`, `entries-core` | In code (4a) | No `data class`: no `copy` aliasing secrets. `close()` closes the secrets, `toString()` prints no field. |
| `ValidationReport` (`canSave`), `FieldError`, `FieldWarning`, `DraftField`, `ValidationError`, `ValidationWarning` | `entries-core` | In code (4a) | Rules in `oss-local-database.md` section 6. |
| `EntryRepository.loadForEdit`, `EntryRepository.update` | `entries-core` | Planned (change 4b) | Need `AuthToken` and re-authentication; added later to the interface. |
| `SecretValue` (with `length`, `useChars` not `inline`, `wrap`) | `engineering-standards-alignment` | In code | Thread-safe close; use after close throws. |
| `VaultError.InsufficientMemory`, `VaultError.InvalidState` | `engineering-standards-alignment` | In code | |
| `VaultResult`, `StorageProblem`, and the `VaultError` entries `Locked`, `AlreadyCreated`, `AuthTokenInvalid`, `PinMismatch`, `UnrecoverableNotAcknowledged`, `NotFound`, `KeyInvalidated`, `IntegrityFailure`, `Storage`, `BackupWrongPassword`, `BackupCorrupted`, `BackupUnsupportedVersion`, `ConfirmationMismatch` | `encryption-and-keys` | In code | `AuthRequired` and `ExportPassword` stay planned until their payload types exist. |
| `VaultError.Validation(report: ValidationReport)` | `entries-core` | In code (4a) | Returned by `entries.create` when the draft has errors. |
| `VaultError.WeakPin(reason: TrivialPinReason?)` | `create-and-unlock` | In code | Returned by `setup.create`: `reason` is a `TrivialPinReason` when the PIN is trivial and `null` when it is incomplete. The catalog listed it as planned until its payload type existed. |
| `SecurityPolicy`, `KdfParams`, `AutoLockTimeout`, `ClipboardTimeout` | `encryption-and-keys` | In code | Validated in `init`; `MINIMUMS` equals `DEFAULT`. |
| `PinnedHttpClientFactory`, `CertificatePins` | `engineering-standards-alignment` | Removed from the public API | Internal; tested with MockWebServer inside the SDK. |
| Everything else in section 3 | — | Planned | |

## 2. Component map

| Public component | Responsibility | Requirements |
|---|---|---|
| `KyuriVault` | Entry point and global vault state | — |
| `VaultSetup` | Create the vault and validate the initial PIN | RF-01, RF-02 |
| `PinKeypad` | Shuffled or fixed keypad layout and PIN buffer | RF-03a, RF-03b, RNF-23 |
| `VaultSession` | Unlock, manual and automatic lock, failed attempts | RF-03 to RF-07, RF-28 |
| `ReAuthenticator` | One-off re-authentication that issues an `AuthToken` | RF-14, RF-15, RF-16 |
| `EntryRepository` | List, search, create, edit and delete entries | RF-08 to RF-14, RF-17 |
| `SecretAccess` | Reveal a secret with expiry | RF-15 |
| `SecureClipboard` | Copy and clear the clipboard | RF-16 |
| `PasswordGenerator` | Passwords, passphrases and strength | RF-18 to RF-21 |
| `SecuritySettings` | Preferences, PIN change and biometrics | RF-05, RF-23, RF-24, RF-28 |
| `SecurityStatusProvider` | Real encryption status for the Security screen | RF-22 |
| `BackupManager` | Export and import `.kvault` | RF-25, RF-26 |
| `VaultWiper` | Full wipe | RF-27 |

SSL pinning (RNF-14) is an internal capability, not a public component (section 3.11).

## 3. Catalog

### 3.1 Entry point — `com.kyuri.vault`

```kotlin
public interface KyuriVault {
    public val state: StateFlow<VaultState>
    public val setup: VaultSetup
    public val keypad: PinKeypad
    public val session: VaultSession
    public val reAuth: ReAuthenticator
    public val entries: EntryRepository
    public val secrets: SecretAccess
    public val clipboard: SecureClipboard
    public val generator: PasswordGenerator
    public val settings: SecuritySettings
    public val status: SecurityStatusProvider
    public val backup: BackupManager
    public val wiper: VaultWiper

    public companion object {
        /**
         * Returns the single vault instance of this process, creating it on the first call. Main-safe: does no
         * disk or Keystore work; `state` starts as [VaultState.Initializing]. Keeps only the application context.
         * Calling it again returns the same instance; a different [config] throws `IllegalStateException`.
         */
        public fun create(context: Context, config: VaultConfig = VaultConfig()): KyuriVault
    }
}

public data class VaultConfig(
    val policy: SecurityPolicy = SecurityPolicy.DEFAULT,
    val databaseName: String = "kyuri_vault.db",
)

public sealed interface VaultState {
    /** The SDK is reading `vault.keys`; the app shows a neutral splash. Initial value. */
    public data object Initializing : VaultState
    /** `vault.keys` does not exist: the app shows creation (HU-01). */
    public data object NotCreated : VaultState
    public data class Locked(
        val biometricEnabled: Boolean,
        val biometricInvalidated: Boolean,
        val lockout: Lockout?,
    ) : VaultState
    public data object Unlocked : VaultState
    /**
     * No PIN can ever open this vault. The only exit is [VaultSetup.resetUnrecoverable], which destroys
     * the data on the device; the app then offers restoring an exported backup or an empty vault.
     */
    public data class Unrecoverable(val reason: UnrecoverableReason) : VaultState
}

public enum class UnrecoverableReason { KEYS_FILE_CORRUPTED, KEY_INVALIDATED, ATTEMPTS_MAC_UNVERIFIABLE }

public data class Lockout(
    val failedAttempts: Int,
    /** True while attempts are rejected; the remaining time is in [VaultSession.lockoutCountdown]. */
    val waiting: Boolean,
    val attemptsBeforeLockout: Int,
    val wipeAtAttempt: Int?,
)
```

The clock is internal (`com.kyuri.vault.internal`): only SDK tests can replace it.

Transitions of `state` (spec `pin-and-unlock`, "Vault state machine"):

| From | Event | To |
|---|---|---|
| `Initializing` | no vault files / valid `vault.keys` / unrecoverable case | `NotCreated` / `Locked` / `Unrecoverable` |
| `NotCreated` | `setup.create` succeeds | `Unlocked` |
| `Locked` | PIN or biometric unlock | `Unlocked` |
| `Locked` | unrecoverable case found while unlocking | `Unrecoverable` |
| `Unlocked` | `lock(reason)` | `Locked` |
| `Locked` / `Unlocked` | wipe attempt reached with wipe enabled; `wiper.wipe` | `NotCreated` |
| `Locked(waiting)` | the wait ends | `Locked(waiting = false)` |
| `Unrecoverable` | `setup.resetUnrecoverable` | `NotCreated` |

### 3.2 Policy — `com.kyuri.vault.policy`

```kotlin
public data class SecurityPolicy(
    val pinLength: Int = 6,
    val freeAttempts: Int = 5,
    val lockoutSchedule: List<Duration> = listOf(30.seconds, 1.minutes, 5.minutes, 15.minutes, 1.hours),
    val wipeAtAttempt: Int = 10,
    val defaultAutoLock: AutoLockTimeout = AutoLockTimeout.MINUTE_1,
    val defaultClipboardTimeout: ClipboardTimeout = ClipboardTimeout.SECONDS_30,
    val revealDuration: Duration = 15.seconds,
    val authTokenTtl: Duration = 30.seconds,
    val kdf: KdfParams = KdfParams.DEFAULT,
    val exportKdf: KdfParams = KdfParams.EXPORT_DEFAULT,
    val minExportPasswordLength: Int = 12,
) {
    /** `init` rejects values below [MINIMUMS]: the app can tighten, never relax. */
    public companion object {
        public val DEFAULT: SecurityPolicy
        public val MINIMUMS: SecurityPolicy
    }
}

public data class KdfParams(val memoryKiB: Int, val iterations: Int, val parallelism: Int) {
    public companion object {
        public val DEFAULT: KdfParams          // 65 536 KiB, 3, 1
        public val EXPORT_DEFAULT: KdfParams   // 262 144 KiB, 4, 1
    }
}

public enum class AutoLockTimeout(public val duration: Duration) {
    SECONDS_30(30.seconds), MINUTE_1(1.minutes), MINUTES_5(5.minutes), MINUTES_15(15.minutes)
}

public enum class ClipboardTimeout(public val duration: Duration) {
    SECONDS_15(15.seconds), SECONDS_30(30.seconds), SECONDS_60(60.seconds)
}
```

### 3.3 Creation and keypad — `com.kyuri.vault.setup`, `com.kyuri.vault.keypad`

```kotlin
public interface VaultSetup {
    public fun validatePin(pin: PinInput): PinValidation
    public fun biometricAvailability(): BiometricAvailability
    /**
     * Creates the vault: generates the VK, records the policy KDF parameters (never lower ones), creates
     * `kyuri_vault_pin_v1` and `kyuri_vault_attempts_v1`, and writes `vault.keys`. A failed or cancelled
     * creation leaves no key or file behind. Main-safe; the SDK borrows `pin` and `confirmation`.
     * Errors: `WeakPin`, `PinMismatch`, `UnrecoverableNotAcknowledged`, `AlreadyCreated`, `InvalidState`,
     * `InsufficientMemory`, `KeyInvalidated`, `Locked`, `Storage`.
     */
    public suspend fun create(
        pin: PinInput,
        confirmation: PinInput,
        acknowledgedUnrecoverable: Boolean,
    ): VaultResult<Unit>
    /**
     * DESTRUCTIVE. Valid only in [VaultState.Unrecoverable]: permanently deletes the database, `vault.keys`
     * and the Keystore keys, and moves to [VaultState.NotCreated]. Requires the same typed confirmation as
     * the full wipe ([VaultWiper.CONFIRMATION_PHRASE]). Not cancellable once started.
     * Errors: `ConfirmationMismatch`, `InvalidState` (any other state).
     */
    public suspend fun resetUnrecoverable(confirmation: String): VaultResult<Unit>
}

public sealed interface PinValidation {
    public data object Valid : PinValidation
    public data object Incomplete : PinValidation
    public data class Trivial(val reason: TrivialPinReason) : PinValidation
}

public enum class TrivialPinReason { ALL_SAME, SEQUENCE, REPETITION, COMMON }

public interface PinKeypad {
    /** New layout on every keypad appearance: `SecureRandom` + Fisher–Yates. */
    public fun newLayout(mode: KeypadMode): KeypadLayout
    public fun newInput(): PinInput
}

public enum class KeypadMode { SHUFFLED, FIXED }

public class KeypadLayout internal constructor(
    public val mode: KeypadMode,
    /** 10 elements: digit placed at each position, top to bottom and left to right. */
    public val digits: List<Int>,
)

/** PIN buffer. Stores digits in a `CharArray` that is cleared on `close()` or after use. */
public class PinInput internal constructor() : AutoCloseable {
    public val length: Int
    public val isComplete: Boolean
    public fun append(digit: Int)
    public fun removeLast()
    public fun clear()
    override fun close()
}
```

### 3.4 Session and re-authentication — `com.kyuri.vault.session`

```kotlin
public interface VaultSession {
    /** Serialized with every other PIN verification; the attempt is counted before the PIN is checked. */
    public suspend fun unlockWithPin(pin: PinInput): UnlockResult
    /**
     * Prepares the biometric `CryptoObject` (Keystore work, off the main thread). `null` if biometrics are
     * not active; detects invalidation and updates `Locked.biometricInvalidated`.
     */
    public suspend fun biometricUnlockRequest(): BiometricRequest?
    public suspend fun unlockWithBiometric(result: BiometricPrompt.AuthenticationResult): UnlockResult
    /** Synchronous: zeroes keys, cancels key-using operations and clears the SDK's clip. No-op unless `Unlocked`. */
    public fun lock(reason: LockReason = LockReason.MANUAL)
    /** The app calls it on every touch and on text input; cheap, resets the idle timer. */
    public fun onUserInteraction()
    /** Remaining wait, measured with a monotonic clock. Emits `null` when there is no active wait. */
    public val lockoutCountdown: StateFlow<Duration?>
}

public sealed interface UnlockResult {
    public data object Success : UnlockResult
    public data class WrongPin(val attemptsBeforeLockout: Int, val attemptsBeforeWipe: Int?) : UnlockResult
    public data class LockedOut(val remaining: Duration) : UnlockResult
    /** Planned with biometrics; not in the current code. */
    public data object BiometricInvalidated : UnlockResult
    /** The wipe attempt was reached (RF-28): the state moves to `NotCreated`. */
    public data object VaultWiped : UnlockResult
    /** Includes `Locked` when a lock was requested while unlocking, and `InvalidState` outside `Locked`/`Unlocked`. */
    public data class Failure(val error: VaultError) : UnlockResult
}

public enum class LockReason { MANUAL, IDLE_TIMEOUT, BACKGROUND_TIMEOUT, TOO_MANY_ATTEMPTS, WIPED }

/** What the app passes to `BiometricPrompt.authenticate`. */
public class BiometricRequest internal constructor(
    public val cryptoObject: BiometricPrompt.CryptoObject,
    public val purpose: AuthPurpose?,
)

public enum class BiometricAvailability { AVAILABLE, NONE_ENROLLED, NOT_STRONG, NO_HARDWARE, UNAVAILABLE }

public interface ReAuthenticator {
    public suspend fun biometricRequest(purpose: AuthPurpose): BiometricRequest?
    public suspend fun withBiometric(purpose: AuthPurpose, result: BiometricPrompt.AuthenticationResult): ReAuthResult
    /**
     * Counts against the same attempt counter as unlocking. Reaching the lockout locks the vault
     * (`LockReason.TOO_MANY_ATTEMPTS`); reaching the wipe attempt with wipe enabled returns [ReAuthResult.VaultWiped].
     */
    public suspend fun withPin(purpose: AuthPurpose, pin: PinInput): ReAuthResult
}

public sealed interface ReAuthResult {
    public data class Granted(val token: AuthToken) : ReAuthResult
    public data class WrongPin(val attemptsBeforeLockout: Int, val attemptsBeforeWipe: Int?) : ReAuthResult
    /** The vault has been locked as well. */
    public data class LockedOut(val remaining: Duration) : ReAuthResult
    /** The wipe attempt was reached: the state moves to `NotCreated`. */
    public data object VaultWiped : ReAuthResult
    public data class Failure(val error: VaultError) : ReAuthResult
}

/**
 * Opaque, single-use (consumed atomically), valid for `authTokenTtl` measured with a monotonic clock and only
 * for its purpose. Invalidated when the vault locks. [expiresAt] is informational.
 */
public class AuthToken internal constructor() {
    public val purpose: AuthPurpose
    public val expiresAt: Instant
}

public enum class AuthPurpose {
    REVEAL_SECRET, COPY_SECRET, EDIT_ENTRY, CHANGE_PIN, TOGGLE_BIOMETRIC,
    TOGGLE_WIPE_ON_FAILURES, EXPORT_BACKUP, WIPE_VAULT,
}
```

### 3.5 Entries — `com.kyuri.vault.entries`

```kotlin
public interface EntryRepository {
    /**
     * Emits `Success(list)` of the entries that match the query, newest change first, again on every change, or
     * `Failure(Storage(...))` when the database cannot be opened or read (never an empty list in its place); after
     * a failure the flow ends and the next unlock starts a new attempt.
     *
     * Does not decrypt secrets: uses only plaintext columns (RNF-19). While the vault is not `Unlocked` it emits
     * `Success(emptyList())`, which is not an error, and stops reading the database; it emits the list again
     * after unlocking.
     */
    public fun observeSummaries(query: EntryQuery = EntryQuery()): Flow<VaultResult<List<EntrySummary>>>
    public suspend fun getDetail(id: EntryId): VaultResult<EntryDetail>
    public fun validate(draft: EntryDraft): ValidationReport
    public suspend fun create(draft: EntryDraft): VaultResult<EntryId>
    // Planned (change 4b), not in code yet:
    public suspend fun loadForEdit(id: EntryId, token: AuthToken): VaultResult<EntryDraft>
    public suspend fun update(id: EntryId, draft: EntryDraft): VaultResult<Unit>
    public suspend fun delete(id: EntryId): VaultResult<Unit>
}

@JvmInline public value class EntryId(public val value: String)

public enum class EntryType { LOGIN, CARD, WIFI, NOTE }
public enum class WifiSecurity { WPA3, WPA2, WEP, OPEN }

public sealed interface EntrySubtitle {
    public data class Username(val value: String) : EntrySubtitle
    public data class CardLast4(val last4: String) : EntrySubtitle   // exactly 4 digits, never more of the number
    public data class Network(val security: WifiSecurity) : EntrySubtitle
}

public data class EntryQuery(val text: String = "", val type: EntryType? = null)

public data class EntrySummary(
    val id: EntryId,
    val type: EntryType,
    val name: String,
    /** `null` for notes and for logins without a username. The app localizes and formats it. */
    val subtitle: EntrySubtitle?,
    val createdAt: Instant,
    val updatedAt: Instant,
)

public sealed interface EntryDetail {
    public val id: EntryId
    public val type: EntryType
    public val name: String
    public val createdAt: Instant
    public val updatedAt: Instant

    // Each subtype also takes the four common properties (`id`, `name`, `createdAt`, `updatedAt`) as its first
    // constructor parameters and derives `type`. Only the specific ones are listed.
    public data class Login(val username: String?, val password: SecretRef) : EntryDetail
    public data class Card(
        val holder: String, val last4: String, val expiry: CardExpiry,
        val isExpired: Boolean, val number: SecretRef, val cvv: SecretRef,
    ) : EntryDetail
    public data class Wifi(val security: WifiSecurity, val password: SecretRef?) : EntryDetail
    public data class Note(/* name = title */ val content: SecretRef) : EntryDetail
}

/** Reference to a secret without its value. */
public data class SecretRef(val entryId: EntryId, val field: SecretField)

public enum class SecretField { LOGIN_PASSWORD, CARD_NUMBER, CARD_CVV, WIFI_PASSWORD, NOTE_CONTENT }

public data class CardExpiry(val month: Int, val year: Int)

/**
 * What the app builds when saving a form. Secrets go as `SecretValue`. Regular classes, not `data class`es:
 * no `copy` sharing a secret between two drafts, and `toString()` prints no secret. Closing a draft closes the
 * secrets it holds; the SDK borrows drafts and never closes them.
 */
public sealed interface EntryDraft : AutoCloseable {
    public val type: EntryType
    public class Login(public val name: String, public val username: String?, public val password: SecretValue) : EntryDraft
    public class Card(
        public val name: String, public val holder: String, public val number: SecretValue,
        public val expiry: String, public val cvv: SecretValue,
    ) : EntryDraft
    public class Wifi(public val name: String, public val security: WifiSecurity?, public val password: SecretValue?) : EntryDraft
    public class Note(public val title: String, public val content: SecretValue) : EntryDraft
}

public data class ValidationReport(val errors: List<FieldError>, val warnings: List<FieldWarning>) {
    public val canSave: Boolean
}

public data class FieldError(val field: DraftField, val error: ValidationError)
public data class FieldWarning(val field: DraftField, val warning: ValidationWarning)

public enum class DraftField {
    NAME, USERNAME, PASSWORD, CARD_HOLDER, CARD_NUMBER, CARD_EXPIRY, CARD_CVV,
    WIFI_SECURITY, WIFI_PASSWORD, NOTE_CONTENT,
}

/** Same codes as section 6 of the database document. */
public enum class ValidationError {
    NameRequired, NameTooLong, UsernameTooLong, PasswordRequired, PasswordTooLong, HolderRequired,
    CardNumberInvalid, ExpiryInvalid, CvvInvalid, SecurityRequired, WifiPasswordRequired,
    WifiPasswordInvalid, ContentRequired, ContentTooLong,
    /** An unpaired surrogate in a text field, secret or not; names the field only. */
    InvalidCharacters,
}

public enum class ValidationWarning { CardExpired, WepObsolete }
```

### 3.6 Secrets and clipboard — `com.kyuri.vault.secrets`

```kotlin
/**
 * Sensitive value. Zeroed on `close()`; does not expose `toString()`. Thread-safe: `close()` waits for a running
 * `useChars` to finish; closing twice does nothing; `useChars` after close throws `IllegalStateException`.
 */
public class SecretValue private constructor() : AutoCloseable {
    public val length: Int
    /** Not `inline`. Do not keep a reference to the array: it is zeroed when the value closes. */
    public fun <R> useChars(block: (CharArray) -> R): R
    override fun close()
    public companion object {
        /** Copies `chars` and clears the original. */
        public fun wrap(chars: CharArray): SecretValue
    }
}

public interface SecretAccess {
    public suspend fun reveal(ref: SecretRef, token: AuthToken): VaultResult<RevealedSecret>
}

/** Closes itself when reaching `expiresAt` or when the vault locks. */
public class RevealedSecret internal constructor() : AutoCloseable {
    public val value: SecretValue
    public val expiresAt: Instant
    public val isClosed: StateFlow<Boolean>
    override fun close()
}

/**
 * Only the latest copy is tracked: a new copy replaces the active ticket and its timer. Secret and generated
 * clips are flagged sensitive. Clearing happens at the timeout and on lock. With window focus it clears only
 * the SDK's own clip; without focus (Android 10+ cannot read the clipboard) it clears blindly only a sensitive
 * clip whose timer is still running. A pending clearing survives process death and runs at the next launch with
 * focus (spec `secrets-and-clipboard`).
 */
public interface SecureClipboard {
    public val active: StateFlow<ClipboardTicket?>
    public fun copyPlain(label: String, text: String): ClipboardTicket
    public suspend fun copySecret(ref: SecretRef, token: AuthToken): VaultResult<ClipboardTicket>
    /** For the Generator: no token required because the value is not stored. Borrows [value]. */
    public fun copyGenerated(value: SecretValue): ClipboardTicket
    /** Clears the active clip now, following the same focus rules. */
    public fun clearNow()
}

public data class ClipboardTicket(val label: String, val clearsAt: Instant, val isSensitive: Boolean)
```

### 3.7 Generator — `com.kyuri.vault.generator`

```kotlin
public interface PasswordGenerator {
    /** CPU only, O(length), no I/O: safe on the main thread. */
    public fun generate(options: PasswordOptions): SecretValue
    /** `suspend`: loads the EFF word list off the main thread on first use. */
    public suspend fun generatePassphrase(options: PassphraseOptions): SecretValue
    /** CPU only, O(n) with n ≤ 1,024, no I/O: safe to call on every keystroke. */
    public fun strength(value: SecretValue): PasswordStrength
}

public data class PasswordOptions(
    val length: Int = 20,               // 8..64
    val uppercase: Boolean = true,
    val lowercase: Boolean = true,
    val digits: Boolean = true,
    val symbols: Boolean = true,
    val avoidAmbiguous: Boolean = false,
) {
    public val isValid: Boolean         // at least one set and length in range
    public companion object {
        /** Maximum 63 and printable ASCII only (WPA2/WPA3). */
        public fun forWifi(base: PasswordOptions = PasswordOptions()): PasswordOptions
    }
}

public data class PassphraseOptions(
    val words: Int = 5,                 // 4..8, EFF list
    val separator: PassphraseSeparator = PassphraseSeparator.HYPHEN,
    val capitalize: Boolean = false,
    val includeNumber: Boolean = true,
)

public enum class PassphraseSeparator(public val char: Char) { HYPHEN('-'), SPACE(' '), DOT('.'), UNDERSCORE('_') }

public enum class PasswordStrength { WEAK, FAIR, STRONG, VERY_STRONG }
```

### 3.8 Settings and status — `com.kyuri.vault.settings`

```kotlin
public interface SecuritySettings {
    public val preferences: StateFlow<SecurityPreferences>
    public suspend fun setAutoLock(timeout: AutoLockTimeout): VaultResult<Unit>
    public suspend fun setClipboardTimeout(timeout: ClipboardTimeout): VaultResult<Unit>
    public suspend fun setWipeOnFailures(enabled: Boolean, token: AuthToken): VaultResult<Unit>
    /** Re-wraps the VK with a new salt; does not re-encrypt entries. */
    public suspend fun changePin(newPin: PinInput, confirmation: PinInput, token: AuthToken): VaultResult<Unit>
    /** Generates the biometric Keystore key (StrongBox when available): Keystore work off the main thread. */
    public suspend fun biometricEnrollRequest(): BiometricRequest?
    public suspend fun enableBiometric(result: BiometricPrompt.AuthenticationResult, token: AuthToken?): VaultResult<Unit>
    public suspend fun disableBiometric(token: AuthToken): VaultResult<Unit>
}

public data class SecurityPreferences(
    val autoLock: AutoLockTimeout,
    val clipboardTimeout: ClipboardTimeout,
    val biometricEnabled: Boolean,
    val wipeOnFailures: Boolean,
)

public interface SecurityStatusProvider {
    public suspend fun current(): SecurityStatus
}

public data class SecurityStatus(
    val keyStorage: KeyStorage,
    val cipher: String,                 // "AES-256-GCM"
    val formatVersion: Int,
    val kdf: KdfParams,
    val biometric: BiometricAvailability,
    val biometricEnabled: Boolean,
    val screenshotsBlocked: Boolean,    // always true (RNF-05)
)

public enum class KeyStorage { STRONGBOX, TEE, SOFTWARE }
```

`token` in `enableBiometric` is `null` only right after creating the vault (HU-02); from Security it is mandatory.

### 3.9 Backup and wipe — `com.kyuri.vault.backup`

```kotlin
public interface BackupManager {
    public fun validateExportPassword(password: SecretValue, confirmation: SecretValue): ExportPasswordValidation
    /** Writes to a temporary file and moves it at the end: never leaves a partial file. */
    public suspend fun export(destination: Uri, password: SecretValue, token: AuthToken): VaultResult<ExportSummary>
    /** Decrypts and verifies the whole file without touching the vault. */
    public suspend fun inspect(source: Uri, password: SecretValue): VaultResult<BackupPreview>
    /** Inserts everything in one transaction; new IDs if any collide. */
    public suspend fun import(preview: BackupPreview): VaultResult<ImportSummary>
}

/** A password of ≥ 12 characters can never be equal to the 6-digit PIN. */
public enum class ExportPasswordValidation { VALID, TOO_SHORT, MISMATCH }

public data class ExportSummary(val entryCount: Int, val bytes: Long, val suggestedName: String)

public class BackupPreview internal constructor() : AutoCloseable {
    public val entryCount: Int
    public val formatVersion: Int
    public val createdAt: Instant
    override fun close()
}

public data class ImportSummary(val imported: Int, val reassignedIds: Int)

public interface VaultWiper {
    /** Deletes the DB, `vault.keys` and the Keystore keys. Final state: `NotCreated`. */
    public suspend fun wipe(confirmation: String, token: AuthToken): VaultResult<Unit>
    public companion object { public const val CONFIRMATION_PHRASE: String = "BORRAR" }
}
```

### 3.10 Results and errors — `com.kyuri.vault`

```kotlin
public sealed interface VaultResult<out T> {
    public data class Success<T>(val value: T) : VaultResult<T>
    public data class Failure(val error: VaultError) : VaultResult<Nothing>
}

public sealed interface VaultError {
    public data object Locked : VaultError
    public data object AlreadyCreated : VaultError
    public data class AuthRequired(val purpose: AuthPurpose) : VaultError
    public data object AuthTokenInvalid : VaultError        // expired, already used or for another purpose
    public data object PinMismatch : VaultError
    /** `reason` is `null` when the PIN is incomplete. */
    public data class WeakPin(val reason: TrivialPinReason?) : VaultError
    public data object UnrecoverableNotAcknowledged : VaultError
    public data class Validation(val report: ValidationReport) : VaultError
    public data object NotFound : VaultError
    public data object KeyInvalidated : VaultError
    public data object IntegrityFailure : VaultError        // GCM tag, AAD or attempts MAC check fails
    public data class Storage(val problem: StorageProblem) : VaultError
    public data class ExportPassword(val problem: ExportPasswordValidation) : VaultError
    public data object BackupWrongPassword : VaultError
    public data object BackupCorrupted : VaultError
    public data class BackupUnsupportedVersion(val version: Int) : VaultError
    public data object ConfirmationMismatch : VaultError
    /** The memory for a key derivation could not be allocated; KDF parameters are never lowered. */
    public data object InsufficientMemory : VaultError
    /** The operation is not valid in the current `VaultState` (for example, unlocking while `NotCreated`). */
    public data object InvalidState : VaultError
}

public enum class StorageProblem { DISK_FULL, IO, DATABASE }
```

### 3.11 Network (demonstration) — internal

There is no public network API. SSL pinning (RNF-14) lives in `com.kyuri.vault.internal.network`:
- an internal `PinnedHttpClientFactory` builds an OkHttp client with a primary and a backup pin (`CertificatePins`);
- it is exercised only by SDK tests against MockWebServer;
- keeping it internal keeps OkHttp out of public signatures, and so out of the app's compile classpath.

The OSS production flavor does not request `INTERNET` (RNF-07). The Security screen row is informational.

## 4. Internal components

They are not API. They are listed to know where each rule lives.

| `internal` package | Content |
|---|---|
| `crypto` | Built: `Argon2Kdf` (Argon2id, one at a time), `Hkdf` (RFC 5869), `AesGcm`, `FieldCipher` (AES-256-GCM, AAD `entry_id:column:ver`), `VaultKeyWrapper`, `KeyHierarchy`. There is no calibrator: the policy KDF parameters are recorded as they are. |
| `keystore` | Built: `DeviceSecretKey` (`kyuri_vault_pin_v1`), `KeystoreHmacKey` (the HMAC key pattern behind both `kyuri_vault_pin_v1` and `kyuri_vault_attempts_v1`). Planned: `BiometricWrapKey` (`kyuri_vault_wrap_v1`), `KeyStorageInspector` |
| `keys` | Built: `VaultKeyHolder` (VK in memory, zeroed on lock), `KeysFileCodec` (binary format of `vault.keys`), `KeysFileStore` (`AtomicFile` plus `vault.keys.prev`), `AttemptsMac` |
| `storage` | Built: `SqlCipherFactory`, `RawDatabaseKey`. Built: `VaultDatabase` (version 1, no DAOs yet), the five Room entities and `buildVaultDatabase` (section 8 of the database document; Room runs its queries on `VaultDispatchers.io`). Planned: DAOs, `SessionStorage` |
| `policy` | `PolicyEnforcer`, `AttemptCounter`, `LockoutCalculator`, `TrivialPinRules`, `IdleTimer` |
| `keypad` | `ShuffledLayoutFactory` (Fisher–Yates with `SecureRandom`) |
| `generator` | `CharsetSampler` (no modulo bias), `EffWordList`, `EntropyEstimator` |
| `backup` | `KvaultWriter`, `KvaultReader`, `KvaultFormat` |
| `session` | `AuthTokenRegistry` (atomic consume), `ProcessLifecycleWatcher` (lock when going to background, re-check on return), `IdleTimer`, `SessionEpoch` |
| `concurrency` | `VaultDispatchers` (the only place naming `Dispatchers.IO`/`Default`), `VaultClock` (monotonic `elapsedRealtime`), `VaultInstanceHolder` (one instance per process), `authMutex`, KDF `Semaphore(1)` |
| `state` | `VaultStateMachine` (only writer of `state`; transitions of section 3.1) |
| `clipboard` | Ticket, nonce marker, pending-clearing file (`noBackupFilesDir/clipboard.pending`) |
| `network` | `PinnedHttpClientFactory`, `CertificatePins` (section 3.11) |

Threads used by the internal components (`kotlin-coroutines` skill):

| Work | Dispatcher |
|---|---|
| Argon2id, AES-GCM over many fields, HKDF, password and passphrase generation, strength | `default` |
| `vault.keys`, Keystore (key generation, `Cipher.init`, HMAC), SAF streams, EFF word list | `io` |
| Room DAOs | `io`, through `setQueryCoroutineContext(dispatchers.io)` |
| `ClipboardManager`, `ProcessLifecycleOwner` registration | Main |

Scopes:
- `vaultScope` lives as long as the process. It runs initialization, clipboard timers and the database close.
- The session scope is a child of `vaultScope`, created on unlock and cancelled by `lock()`. It runs the idle timer, reveals and every operation that uses keys.

## 5. What the app does

- Creates a single `KyuriVault` in `Application` and injects it into the ViewModels.
- Enables `FLAG_SECURE` on the `Activity` (RNF-05) and detects TalkBack to request `KeypadMode.FIXED` (RNF-23).
- Shows `BiometricPrompt` with the `BiometricRequest` provided by the SDK and returns the result to it.
- Navigates according to `KyuriVault.state`:

  | State | Screen |
  |---|---|
  | `Initializing` | Neutral splash |
  | `NotCreated` | Creation |
  | `Locked` | Keypad |
  | `Unlocked` | Bar with Vault, Generator and Security |
  | `Unrecoverable` | Explanation, then destructive reset (typed `BORRAR`), then restore a backup or start empty |

- Calls `session.onUserInteraction()` from `Activity.onUserInteraction()` and on text input.
- Enters secrets in secure text fields. It copies them into a `SecretValue` without a `String`, clears the field after handing it over and on lock, and never saves it in instance state.
- Renders forms, errors (`ValidationReport`), countdowns (`lockoutCountdown`, `RevealedSecret.expiresAt`, `ClipboardTicket.clearsAt`) and confirmation dialogs.
- Closes every `SecretValue`, `PinInput`, `EntryDraft`, `RevealedSecret` and `BackupPreview` when it stops using it.
- Never converts a `SecretValue` into a `String` outside the `TextField` that displays it.

## 6. Contract tests

| Test | Type | Verifies |
|---|---|---|
| Public surface | Build | `checkKotlinAbi` (ABI validation built into the Kotlin Gradle plugin) detects any change in the API. |
| No type leaks | Unit | No public signature exposes `ByteArray`, `SecretKey`, Room entities, `Cipher`, OkHttp, SQLCipher or argon2kt types. Implemented as a scan of the ABI dump `vault-sdk/api/vault-sdk.api` for `[B`, `java/security/`, `javax/crypto/`, `argon2kt`, `net/zetetic`, `androidx/sqlite`, `androidx/room` and `com/kyuri/vault/internal`. |
| No replaceable security dependencies | Unit | No public signature accepts or exposes a clock, a coroutine dispatcher or a random number generator. |
| Single instance | Unit | Two `KyuriVault.create` calls return the same instance. |
| Initial state | Unit and instrumented | `state` starts as `Initializing` and settles to `NotCreated` on a fresh install; `create` triggers no StrictMode violation. |
| Secret value lifecycle | Unit | Double close is a no-op; `useChars` after close throws; close waits for a running read. |
| Cancellation | Unit | A cancelled caller receives `CancellationException`, never a result, and the operation's buffers are zeroed. |
| Single-use token | Unit | Using an `AuthToken` twice, expired or for another purpose returns `AuthTokenInvalid`. |
| Lock clears memory | Instrumented | After `lock()`, open `RevealedSecret` and `PinInput` instances are zeroed. |
| Minimum policy | Unit | `SecurityPolicy` with values below `MINIMUMS` throws `IllegalArgumentException`. |
| Safe `toString()` | Unit | `SecretValue`, `PinInput`, `AuthToken` and every `EntryDraft` subtype do not print their content. |
| Entries contract | Unit | Exhaustive `when` over `EntryDetail` and `EntryDraft`; closing a draft closes its secrets; `ValidationReport.canSave` ignores warnings; `VaultError.Validation` wraps its report. |
