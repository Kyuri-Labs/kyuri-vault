package com.kyuri.vault.internal

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.crypto.KeyHierarchy
import com.kyuri.vault.internal.crypto.VaultKeyWrapper
import com.kyuri.vault.internal.keys.AttemptsMac
import com.kyuri.vault.internal.keys.KeysFileRecord
import com.kyuri.vault.internal.keys.KeysRecordHolder
import com.kyuri.vault.internal.keys.KeysStorage
import com.kyuri.vault.internal.keystore.KeystoreKey
import com.kyuri.vault.internal.keystore.toVaultResult
import com.kyuri.vault.internal.state.VaultStateMachine
import com.kyuri.vault.policy.SecurityPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** What creation touches: the storage and Keystore keys, the key hierarchy and the in-memory record. */
@Suppress("LongParameterList") // one collaborator per concern of the creation; each has its own test seam
internal class SetupComponents(
    val keys: KeysStorage,
    val pinKey: KeystoreKey,
    val attemptsKey: KeystoreKey,
    val attemptsMac: AttemptsMac,
    val holder: KeysRecordHolder,
    val eraser: VaultEraser,
    val hierarchy: KeyHierarchy,
    val wrapper: VaultKeyWrapper,
)

/**
 * Steps 3 to 7 of design D4, for a PIN that already passed the argument checks. The caller holds the vault `Mutex`
 * and the state is `NotCreated`.
 *
 * Any failure or cancellation before the commit runs [rollback] under `NonCancellable`: it ends any session and
 * runs [VaultEraser], which deletes `vault.keys`, the database files (there are none yet) and both Keystore keys and
 * drops the in-memory record. Cancellation is rethrown; a typed failure is returned; an unexpected exception is
 * returned as `Storage(IO)`. The scratch arrays of one run live in [Material] and are zeroed in `finally`.
 */
internal class VaultCreation(
    private val machine: VaultStateMachine,
    private val policy: SecurityPolicy,
    private val clock: VaultClock,
    private val dispatchers: VaultDispatchers,
    private val sessions: SessionHost,
    private val parts: SetupComponents,
) {
    /** [pin] is the caller's copy of the digits; it is read and never kept, and the caller zeroes it. */
    // rollback runs under NonCancellable and the exception is rethrown right after (design D4)
    @Suppress("SuspendFunSwallowedCancellation")
    suspend fun run(pin: CharArray): VaultResult<Unit> {
        val material = Material()
        return try {
            val outcome = build(pin, material) ?: commit(material)
            if (outcome is VaultResult.Failure) rollback()
            outcome
        } catch (e: CancellationException) {
            rollback()
            throw e
        } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
            // The message is not inspected or logged; it could carry anything.
            rollback()
            VaultResult.Failure(VaultError.Storage(StorageProblem.IO))
        } finally {
            material.zero()
        }
    }

    /** Steps 3 to 6. Returns the first failure, or `null` when `vault.keys` is written and adopted. */
    private suspend fun build(pin: CharArray, material: Material): VaultResult.Failure? {
        val failure =
            parts.pinKey.delete().failureOrNull()
                ?: parts.attemptsKey.delete().failureOrNull()
                ?: parts.pinKey.create().failureOrNull()
                ?: parts.attemptsKey.create().failureOrNull()
        return failure ?: deriveAndWrite(pin, material)
    }

    private suspend fun deriveAndWrite(pin: CharArray, material: Material): VaultResult.Failure? {
        val salt = parts.hierarchy.newSalt().also { material.salt = it }
        val vaultKey = parts.hierarchy.newVaultKey().also { material.vaultKey = it }
        val kek =
            when (val derived = parts.hierarchy.deriveKek(pin, salt, policy.kdf)) {
                is VaultResult.Failure -> return derived
                is VaultResult.Success -> derived.value.also { material.kek = it }
            }
        val wrapped =
            withContext(dispatchers.default) {
                parts.wrapper.wrap(kek, vaultKey).also { material.wrapped = it }
            }
        return write(record(salt, wrapped))
    }

    private fun record(salt: ByteArray, wrapped: ByteArray): KeysFileRecord =
        KeysFileRecord(
            kdfSalt = salt,
            kdf = policy.kdf,
            vkWrappedByPin = wrapped,
            vkWrappedByBiometric = null,
            failedAttempts = 0,
            lockoutRemainingMs = 0,
            lockoutStep = 0,
            wipeAfterFailures = false,
            autoLock = policy.defaultAutoLock,
            clipboardTimeout = policy.defaultClipboardTimeout,
            createdAtMs = clock.now().toEpochMilliseconds(),
            // Replaced by the real MAC when the record is sealed.
            attemptsMac = ByteArray(MAC_LENGTH),
        )

    private suspend fun write(unsealed: KeysFileRecord): VaultResult.Failure? =
        when (val sealed = parts.attemptsMac.seal(unsealed).toVaultResult()) {
            is VaultResult.Failure -> sealed
            is VaultResult.Success ->
                parts.keys.write(sealed.value).failureOrNull() ?: run {
                    parts.holder.adopt(sealed.value)
                    null
                }
        }

    /**
     * Step 7. Nothing here suspends, so a cancellation cannot fall between the write and the state change.
     * The session takes the Vault Key; [Material] no longer zeroes it.
     */
    private fun commit(material: Material): VaultResult<Unit> {
        // Session start and state change are one critical section of the session host, so a concurrent lock() cannot
        // end the session in between. A refusal cannot happen under the vault mutex; if it did, the session is ended
        // (zeroing the key) and the caller rolls everything back.
        return if (sessions.startAndPublish(material.releaseVaultKey()) { machine.markUnlockedByCreation() }) {
            VaultResult.Success(Unit)
        } else {
            VaultResult.Failure(VaultError.InvalidState)
        }
    }

    private suspend fun rollback() {
        withContext(NonCancellable) {
            sessions.end()
            parts.eraser.erase()
        }
    }

    private fun VaultResult<*>.failureOrNull(): VaultResult.Failure? = this as? VaultResult.Failure

    /** The secret and intermediate arrays of one creation, so that one `finally` zeroes whatever exists. */
    private class Material {
        var salt: ByteArray? = null
        var vaultKey: ByteArray? = null
        var kek: ByteArray? = null
        var wrapped: ByteArray? = null

        /** Hands the Vault Key to the session, which zeroes it later; it is no longer zeroed here. */
        fun releaseVaultKey(): ByteArray = checkNotNull(vaultKey).also { vaultKey = null }

        fun zero() {
            salt?.fill(0)
            vaultKey?.fill(0)
            kek?.fill(0)
            wrapped?.fill(0)
        }
    }

    private companion object {
        const val MAC_LENGTH = 32
    }
}
