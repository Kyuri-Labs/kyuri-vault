package com.kyuri.vault.internal

import com.kyuri.vault.StorageProblem
import com.kyuri.vault.UnrecoverableReason
import com.kyuri.vault.VaultConfig
import com.kyuri.vault.VaultError
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.crypto.VaultKeyWrapper
import com.kyuri.vault.internal.keys.KeysFileCodec
import com.kyuri.vault.internal.keys.KeysFileLoad
import com.kyuri.vault.internal.keys.KeysFileRecord
import com.kyuri.vault.internal.keys.testLimits
import com.kyuri.vault.internal.keystore.KeystoreOutcome
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.policy.AutoLockTimeout
import com.kyuri.vault.policy.ClipboardTimeout
import com.kyuri.vault.policy.KdfParams
import com.kyuri.vault.policy.SecurityPolicy
import com.kyuri.vault.setup.PinValidation
import com.kyuri.vault.setup.TrivialPinReason
import com.lambdapioneer.argon2kt.Argon2Exception
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

/** `setup.create` (design D4) against fakes for the Keystore, `vault.keys` and the native Argon2. */
@OptIn(ExperimentalCoroutinesApi::class)
class DefaultVaultSetupTest {
    @TempDir
    lateinit var dir: File

    private val good = "385386"
    private val other = "385395"

    private fun input(digits: String): PinInput =
        PinInput(6).also { pin -> digits.forEach { pin.append(it - '0') } }

    private fun TestScope.fresh(config: VaultConfig = VaultConfig()): VaultFixture {
        val fx = VaultFixture(this, dir, config)
        fx.pinKey.present = false
        fx.attemptsKey.present = false
        advanceUntilIdle()
        assertEquals(VaultState.NotCreated, fx.vault.state.value)
        return fx
    }

    private suspend fun VaultFixture.create(
        pin: String = good,
        confirmation: String = pin,
        acknowledged: Boolean = true,
    ): VaultResult<Unit> =
        input(pin).use { p -> input(confirmation).use { c -> vault.setup.create(p, c, acknowledged) } }

    private fun failure(error: VaultError) = VaultResult.Failure(error)

    private fun VaultFixture.assertNothingCreated() {
        assertEquals(VaultState.NotCreated, vault.state.value)
        assertFalse(pinKey.present, "PIN key")
        assertFalse(attemptsKey.present, "attempts key")
        assertFalse(keys.filesExist, "vault.keys")
        assertTrue(keys.written.isEmpty() || !keys.filesExist)
        assertNull(vault.sessions.current)
        assertFalse(vault.vaultMutex.isLocked)
        assertFalse(anyDatabaseFile)
    }

    private fun VaultFixture.assertNothingTouched() {
        assertEquals(0, pinKey.creates)
        assertEquals(0, attemptsKey.creates)
        assertEquals(0, deviceSecret.calls)
        assertEquals(0, argon2.calls)
        assertTrue(keys.written.isEmpty())
        assertTrue(events.isEmpty(), "no delete either: $events")
        assertEquals(VaultState.NotCreated, vault.state.value)
    }

    private fun assertZero(label: String, array: ByteArray) =
        assertTrue(array.all { it == 0.toByte() }, "$label was not zeroed")

    /** Salt, a discarded Vault Key, the KEK, the device secret and the wrapped copy are all zero. */
    private fun VaultFixture.assertScratchZeroed(vaultKeyZeroed: Boolean) {
        random.filled.getOrNull(0)?.let { assertZero("salt", it) }
        if (vaultKeyZeroed) random.filled.getOrNull(1)?.let { assertZero("vault key", it) }
        wrapper.keks.forEach { assertZero("kek", it) }
        wrapper.wrapped.forEach { assertZero("wrapped copy", it) }
        deviceSecret.handedOut.forEach { assertZero("device secret", it) }
    }

    // --- Success ---

    @Test
    fun `creation succeeds, writes a valid record with counter 0 and moves to Unlocked`() =
        runTest {
            val fx = fresh()

            assertEquals(VaultResult.Success(Unit), fx.create())

            assertEquals(VaultState.Unlocked, fx.vault.state.value)
            assertTrue(fx.keys.filesExist)
            assertTrue(fx.pinKey.present)
            assertTrue(fx.attemptsKey.present)
            assertEquals(1, fx.keys.written.size)
            val stored = fx.keys.written.single()
            assertTrue(fx.macIsValid(stored))
            // The record survives the real file format.
            val parsed = KeysFileCodec.parse(KeysFileCodec.serialize(stored, testLimits), testLimits) as KeysFileRecord
            assertEquals(stored, parsed)
            assertEquals(0, parsed.failedAttempts)
            assertEquals(0L, parsed.lockoutRemainingMs)
            assertEquals(0, parsed.lockoutStep)
            assertFalse(parsed.wipeAfterFailures)
            assertEquals(AutoLockTimeout.MINUTE_1, parsed.autoLock)
            assertEquals(ClipboardTimeout.SECONDS_30, parsed.clipboardTimeout)
            assertNull(parsed.vkWrappedByBiometric)
            assertEquals(0L, parsed.createdAtMs)
            assertEquals(VaultKeyWrapper.WRAPPED_LENGTH, parsed.vkWrappedByPin.size)
            assertFalse(fx.vault.vaultMutex.isLocked)
        }

    @Test
    fun `the session holds the Vault Key that the record unwraps to, and ending it zeroes the key`() =
        runTest {
            val fx = fresh()
            fx.create()

            val session = fx.vault.sessions.current!!
            assertTrue(session.job.isActive)
            assertTrue(fx.vault.sessions.epoch >= 1)
            val record = fx.keys.written.single()
            val derived = fx.hierarchy.deriveKek(good.toCharArray(), record.kdfSalt, record.kdf)
            val kek = (derived as VaultResult.Success).value
            val unwrapped = (VaultKeyWrapper().unwrap(kek, record.vkWrappedByPin) as VaultResult.Success).value
            session.keyHolder.use { assertArrayEquals(unwrapped, it) }
            // The scratch copies are zero; the Vault Key now belongs to the session.
            fx.assertScratchZeroed(vaultKeyZeroed = false)
            assertTrue(fx.random.filled[1].any { it != 0.toByte() })
            val epoch = fx.vault.sessions.epoch

            fx.vault.sessions.end()

            assertZero("session vault key", fx.random.filled[1])
            assertFalse(session.job.isActive)
            assertTrue(fx.vault.sessions.epoch > epoch)
        }

    @Test
    fun `the policy KDF parameters are recorded exactly and are the ones Argon2 receives`() =
        runTest {
            val fx = fresh()
            fx.create()
            assertEquals(KdfParams(65_536, 3, 1), fx.keys.written.single().kdf)
            assertEquals(listOf(KdfParams(65_536, 3, 1)), fx.argon2.params)
            assertEquals(listOf(good), fx.argon2.passwords)
        }

    @Test
    fun `a stricter policy is recorded as given, never lowered`() =
        runTest {
            val strict = KdfParams(memoryKiB = 131_072, iterations = 4, parallelism = 2)
            val policy = SecurityPolicy(
                kdf = strict,
                defaultAutoLock = AutoLockTimeout.MINUTES_15,
                defaultClipboardTimeout = ClipboardTimeout.SECONDS_60,
            )
            val fx = fresh(VaultConfig(policy = policy))
            fx.create()
            assertEquals(strict, fx.keys.written.single().kdf)
            assertEquals(listOf(strict), fx.argon2.params)
            assertEquals(AutoLockTimeout.MINUTES_15, fx.keys.written.single().autoLock)
            assertEquals(ClipboardTimeout.SECONDS_60, fx.keys.written.single().clipboardTimeout)
        }

    @Test
    fun `stale Keystore keys are deleted before the new ones are created`() =
        runTest {
            val fx = fresh()
            fx.pinKey.present = true
            fx.attemptsKey.present = true
            fx.pinKey.onCreate = { fx.events += "pin.create" }
            fx.attemptsKey.onCreate = { fx.events += "attempts.create" }

            assertEquals(VaultResult.Success(Unit), fx.create())

            assertEquals(listOf("pin.delete", "attempts.delete", "pin.create", "attempts.create"), fx.events)
        }

    @Test
    fun `a stale key that cannot be deleted fails the creation and creates nothing`() =
        runTest {
            val fx = fresh()
            fx.pinKey.present = true
            fx.pinKey.deleteResult = StorageIo

            assertEquals(StorageIo, fx.create())

            assertEquals(0, fx.pinKey.creates)
            assertEquals(0, fx.attemptsKey.creates)
            assertEquals(0, fx.deviceSecret.calls)
            assertFalse(fx.keys.filesExist)
            assertEquals(VaultState.NotCreated, fx.vault.state.value)
            assertFalse(fx.vault.vaultMutex.isLocked)
        }

    // --- Argument checks ---

    @Test
    fun `confirmation mismatch creates nothing`() =
        runTest {
            val fx = fresh()
            assertEquals(failure(VaultError.PinMismatch), fx.create(good, other))
            fx.assertNothingTouched()
            assertFalse(fx.vault.vaultMutex.isLocked)
        }

    @Test
    fun `a confirmation that differs only in its last digit or its length is a mismatch`() =
        runTest {
            val fx = fresh()
            assertEquals(failure(VaultError.PinMismatch), fx.create(good, "385387"))
            assertEquals(failure(VaultError.PinMismatch), fx.create(good, "38538"))
            assertEquals(failure(VaultError.PinMismatch), fx.create(good, ""))
            fx.assertNothingTouched()
        }

    @Test
    fun `warning not acknowledged creates nothing`() =
        runTest {
            val fx = fresh()
            assertEquals(failure(VaultError.UnrecoverableNotAcknowledged), fx.create(acknowledged = false))
            fx.assertNothingTouched()
        }

    @Test
    fun `each trivial reason is a WeakPin with that reason and nothing is created`() =
        runTest {
            val fx = fresh()
            val cases = mapOf(
                "111111" to TrivialPinReason.ALL_SAME,
                "123456" to TrivialPinReason.SEQUENCE,
                "654321" to TrivialPinReason.SEQUENCE,
                "121212" to TrivialPinReason.REPETITION,
                "123123" to TrivialPinReason.REPETITION,
                "150790" to TrivialPinReason.COMMON,
            )
            cases.forEach { (pin, reason) ->
                assertEquals(failure(VaultError.WeakPin(reason)), fx.create(pin), pin)
            }
            fx.assertNothingTouched()
        }

    @Test
    fun `an incomplete PIN is WeakPin with a null reason, even when the confirmation matches`() =
        runTest {
            val fx = fresh()
            assertEquals(failure(VaultError.WeakPin(null)), fx.create("12345"))
            assertEquals(failure(VaultError.WeakPin(null)), fx.create(""))
            assertEquals(failure(VaultError.WeakPin(null)), fx.create("111"))
            fx.assertNothingTouched()
        }

    @Test
    fun `with several wrong arguments the PIN is judged first, then the mismatch, then the warning`() =
        runTest {
            val fx = fresh()
            assertEquals(failure(VaultError.WeakPin(TrivialPinReason.ALL_SAME)), fx.create("111111", other, false))
            assertEquals(failure(VaultError.PinMismatch), fx.create(good, other, false))
            // A weak confirmation does not matter: the PIN itself is fine and the two differ.
            assertEquals(failure(VaultError.PinMismatch), fx.create(good, "111111", true))
            assertEquals(failure(VaultError.UnrecoverableNotAcknowledged), fx.create(good, good, false))
            fx.assertNothingTouched()
        }

    @Test
    fun `validatePin delegates to the validator`() =
        runTest {
            val fx = fresh()
            input("").use { assertEquals(PinValidation.Incomplete, fx.vault.setup.validatePin(it)) }
            input(good).use { assertEquals(PinValidation.Valid, fx.vault.setup.validatePin(it)) }
        }

    // --- State ---

    @Test
    fun `an existing vault in Locked is AlreadyCreated and vault keys is not modified`() =
        runTest {
            val fx = VaultFixture(this, dir)
            val record = fx.sealed()
            fx.keys.stored(record)
            advanceUntilIdle()
            assertTrue(fx.vault.state.value is VaultState.Locked)

            assertEquals(failure(VaultError.AlreadyCreated), fx.create())
            // Even a call with bad arguments reports the state first.
            assertEquals(failure(VaultError.AlreadyCreated), fx.create("111111", other, false))

            assertTrue(fx.keys.written.isEmpty())
            assertSame(record, (fx.keys.load as KeysFileLoad.Valid).record)
            assertEquals(0, fx.pinKey.creates)
            assertTrue(fx.events.isEmpty())
            assertTrue(fx.pinKey.present)
            assertTrue(fx.vault.state.value is VaultState.Locked)
        }

    @Test
    fun `an existing vault in Unlocked is AlreadyCreated and the second call changes nothing`() =
        runTest {
            val fx = fresh()
            fx.create()
            val record = fx.keys.written.single()
            val epoch = fx.vault.sessions.epoch
            val eventsBefore = fx.events.size

            assertEquals(failure(VaultError.AlreadyCreated), fx.create(other))

            assertEquals(1, fx.keys.written.size)
            assertSame(record, fx.keys.written.single())
            assertEquals(eventsBefore, fx.events.size)
            assertEquals(1, fx.pinKey.creates)
            assertEquals(epoch, fx.vault.sessions.epoch)
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
        }

    @Test
    fun `from Initializing creation is InvalidState and touches nothing`() =
        runTest {
            val fx = VaultFixture(this, dir)
            assertEquals(VaultState.Initializing, fx.vault.state.value)

            assertEquals(failure(VaultError.InvalidState), fx.create())

            assertEquals(0, fx.pinKey.creates)
            assertTrue(fx.keys.written.isEmpty())
            assertEquals(0, fx.argon2.calls)
        }

    @Test
    fun `from Unrecoverable creation is InvalidState and nothing is deleted`() =
        runTest {
            val fx = VaultFixture(this, dir)
            fx.keys.stored(fx.sealed())
            fx.pinKey.present = false
            advanceUntilIdle()
            assertEquals(VaultState.Unrecoverable(UnrecoverableReason.KEY_INVALIDATED), fx.vault.state.value)
            fx.events.clear()

            assertEquals(failure(VaultError.InvalidState), fx.create())

            assertTrue(fx.events.isEmpty())
            assertEquals(0, fx.pinKey.creates)
            assertTrue(fx.keys.filesExist)
        }

    @Test
    fun `a pending reload that fails again returns Storage and touches nothing`() =
        runTest {
            val fx = VaultFixture(this, dir)
            fx.keys.filesExist = true
            fx.keys.readError = IllegalStateException("boom")
            advanceUntilIdle()
            assertTrue(fx.vault.needsReload)
            fx.events.clear()

            assertEquals(StorageIo, fx.create())

            assertTrue(fx.vault.needsReload)
            assertEquals(0, fx.pinKey.creates)
            assertEquals(0, fx.argon2.calls)
            assertTrue(fx.events.isEmpty())
            assertTrue(fx.keys.written.isEmpty())
            assertFalse(fx.vault.vaultMutex.isLocked)
        }

    @Test
    fun `a pending reload that works resolves the state and then creates`() =
        runTest {
            val fx = VaultFixture(this, dir)
            fx.pinKey.present = false
            fx.attemptsKey.present = false
            fx.keys.readError = IllegalStateException("boom")
            fx.keys.filesExist = true
            advanceUntilIdle()
            assertTrue(fx.vault.needsReload)
            fx.keys.readError = null
            fx.keys.filesExist = false

            assertEquals(VaultResult.Success(Unit), fx.create())

            assertFalse(fx.vault.needsReload)
            assertEquals(VaultState.Unlocked, fx.vault.state.value)
        }

    @Test
    fun `two concurrent creations produce one vault and one AlreadyCreated`() =
        runTest {
            val fx = fresh()
            val first = async { fx.create() }
            val second = async { fx.create() }

            val results = listOf(first.await(), second.await())

            assertEquals(1, results.count { it == VaultResult.Success(Unit) })
            assertEquals(1, results.count { it == failure(VaultError.AlreadyCreated) })
            assertEquals(1, fx.keys.written.size)
            assertEquals(1, fx.pinKey.creates)
        }

    // --- Failures roll back ---

    @Test
    fun `lack of memory returns InsufficientMemory and leaves nothing behind`() =
        runTest {
            val fx = fresh()
            fx.argon2.failure = Argon2Exception.fromErrorCode(-22)

            assertEquals(failure(VaultError.InsufficientMemory), fx.create())

            fx.assertNothingCreated()
            assertEquals(listOf(KdfParams.DEFAULT), fx.argon2.params)
            assertTrue(fx.events.containsAll(listOf("keys.delete", "pin.delete", "attempts.delete")))
            fx.assertScratchZeroed(vaultKeyZeroed = true)
        }

    @Test
    fun `an unexpected native error is rolled back and returned as Storage IO`() =
        runTest {
            val fx = fresh()
            fx.argon2.failure = Argon2Exception.fromErrorCode(OTHER_CODE)

            assertEquals(StorageIo, fx.create())

            fx.assertNothingCreated()
            fx.assertScratchZeroed(vaultKeyZeroed = true)
        }

    @Test
    fun `an unexpected exception while wrapping is rolled back and returned as Storage IO`() =
        runTest {
            val fx = fresh()
            fx.wrapper.onWrap = { throw IllegalStateException("boom") }

            assertEquals(StorageIo, fx.create())

            fx.assertNothingCreated()
            fx.assertScratchZeroed(vaultKeyZeroed = true)
        }

    @Test
    fun `Keystore failures while deriving are returned as typed errors and rolled back`() =
        runTest {
            val cases = listOf(
                KeystoreOutcome.Failure(VaultError.KeyInvalidated) to VaultError.KeyInvalidated,
                KeystoreOutcome.DeviceLocked to VaultError.Locked,
                KeystoreOutcome.Failure(VaultError.Storage(StorageProblem.IO)) to VaultError.Storage(StorageProblem.IO),
            )
            cases.forEach { (outcome, expected) ->
                val fx = fresh()
                fx.deviceSecret.outcome = outcome

                assertEquals(failure(expected), fx.create())

                fx.assertNothingCreated()
                assertEquals(0, fx.argon2.calls, "the Keystore is asked before Argon2")
                fx.assertScratchZeroed(vaultKeyZeroed = true)
            }
        }

    @Test
    fun `a failure creating the second key deletes the first`() =
        runTest {
            val fx = fresh()
            fx.attemptsKey.createResult = VaultResult.Failure(VaultError.KeyInvalidated)

            assertEquals(failure(VaultError.KeyInvalidated), fx.create())

            assertEquals(1, fx.pinKey.creates)
            assertEquals(1, fx.attemptsKey.creates)
            fx.assertNothingCreated()
            assertEquals(0, fx.deviceSecret.calls)
        }

    @Test
    fun `a failure creating the first key never creates the second`() =
        runTest {
            val fx = fresh()
            fx.pinKey.createResult = StorageIo

            assertEquals(StorageIo, fx.create())

            assertEquals(0, fx.attemptsKey.creates)
            fx.assertNothingCreated()
        }

    @Test
    fun `a write failure is returned as it is and rolls everything back`() =
        runTest {
            val fx = fresh()
            val diskFull = VaultResult.Failure(VaultError.Storage(StorageProblem.DISK_FULL))
            fx.keys.writeResult = diskFull

            assertEquals(diskFull, fx.create())

            fx.assertNothingCreated()
            assertTrue(fx.events.contains("keys.delete"))
            fx.assertScratchZeroed(vaultKeyZeroed = true)
        }

    @Test
    fun `a partial vault keys left by a failed write is deleted by the rollback`() =
        runTest {
            val fx = fresh()
            fx.keys.writeResult = StorageIo
            fx.keys.filesExist = true // a half-written file

            assertEquals(StorageIo, fx.create())

            assertFalse(fx.keys.filesExist)
            fx.assertNothingCreated()
        }

    @Test
    fun `a device locked while sealing the MAC is Locked and rolled back`() =
        runTest {
            val fx = fresh()
            fx.attemptsKey.computeFailure = KeystoreOutcome.DeviceLocked

            assertEquals(failure(VaultError.Locked), fx.create())

            fx.assertNothingCreated()
            assertTrue(fx.keys.written.isEmpty())
        }

    @Test
    fun `a rollback step that fails does not stop the others`() =
        runTest {
            val fx = fresh()
            fx.argon2.failure = Argon2Exception.fromErrorCode(-22)
            fx.keys.deleteResult = StorageIo

            assertEquals(failure(VaultError.InsufficientMemory), fx.create())

            assertFalse(fx.pinKey.present)
            assertFalse(fx.attemptsKey.present)
            assertEquals(VaultState.NotCreated, fx.vault.state.value)
        }

    // --- Cancellation ---

    private suspend fun TestScope.assertCancelled(
        fx: VaultFixture,
        arm: (cancel: () -> Unit) -> Unit,
        advance: suspend (cancel: () -> Unit) -> Unit = {},
    ) {
        lateinit var call: Deferred<VaultResult<Unit>>
        arm { call.cancel() }
        call = async(start = CoroutineStart.LAZY) { fx.create() }
        call.start()
        advance { call.cancel() }
        assertThrows<CancellationException> { call.await() }
        fx.assertNothingCreated()
        fx.assertScratchZeroed(vaultKeyZeroed = true)
        assertNull(fx.vault.sessions.current)
    }

    @Test
    fun `cancelled after the first key was created leaves nothing`() =
        runTest {
            val fx = fresh()
            assertCancelled(fx, arm = { cancel ->
                fx.attemptsKey.onCreate = {
                    cancel()
                    yield()
                }
            })
            assertEquals(1, fx.pinKey.creates)
        }

    @Test
    fun `cancelled after both keys were created, while the device secret is requested`() =
        runTest {
            val fx = fresh()
            assertCancelled(fx, arm = { cancel ->
                fx.deviceSecret.onCompute = {
                    cancel()
                    yield()
                }
            })
            assertEquals(1, fx.attemptsKey.creates)
            assertEquals(0, fx.argon2.calls)
        }

    @Test
    fun `cancelled inside the native Argon2 call leaves nothing and zeroes the result`() =
        runTest {
            val fx = fresh()
            assertCancelled(fx, arm = { cancel -> fx.argon2.onHash = { cancel() } })
            assertEquals(1, fx.argon2.calls)
            assertTrue(fx.wrapper.keks.isEmpty(), "no KEK was ever produced")
        }

    @Test
    fun `cancelled after the derivation, while the Vault Key is wrapped`() =
        runTest {
            val fx = fresh()
            assertCancelled(fx, arm = { cancel -> fx.wrapper.onWrap = { cancel() } })
            assertEquals(1, fx.wrapper.keks.size)
        }

    @Test
    fun `cancelled while vault keys is being written leaves nothing`() =
        runTest {
            val fx = fresh()
            fx.keys.writeDelayMs = 100
            assertCancelled(
                fx,
                arm = {},
                advance = { cancel ->
                    advanceTimeBy(50)
                    cancel()
                },
            )
            assertTrue(fx.keys.written.isEmpty())
        }

    @Test
    fun `cancelled right after vault keys was written still deletes it`() =
        runTest {
            val fx = fresh()
            assertCancelled(fx, arm = { cancel ->
                fx.keys.onWritten = {
                    cancel()
                    yield()
                }
            })
            assertEquals(1, fx.keys.written.size)
            assertTrue(fx.events.contains("keys.delete"))
        }

    @Test
    fun `cancelled while waiting for the vault lock creates and deletes nothing`() =
        runTest {
            val fx = fresh()
            fx.vault.vaultMutex.lock()
            val call = async { fx.create() }
            runCurrent()

            call.cancel()
            fx.vault.vaultMutex.unlock()
            advanceUntilIdle()

            assertThrows<CancellationException> { call.await() }
            fx.assertNothingTouched()
        }

    // --- Borrowed PinInput ---

    @Test
    fun `the PinInputs are not closed or changed, on success and on every failure`() =
        runTest {
            val fx = fresh()
            val pin = input(good)
            val confirmation = input(good)
            try {
                fx.argon2.failure = Argon2Exception.fromErrorCode(-22)
                fx.vault.setup.create(pin, confirmation, true)
                fx.argon2.failure = null
                fx.vault.setup.create(pin, confirmation, false)
                assertEquals(VaultResult.Success(Unit), fx.vault.setup.create(pin, confirmation, true))
                assertEquals(failure(VaultError.AlreadyCreated), fx.vault.setup.create(pin, confirmation, true))

                listOf(pin, confirmation).forEach { held ->
                    assertEquals(6, held.length)
                    assertTrue(held.isComplete)
                    held.useChars { chars, length -> assertEquals(good, String(chars, 0, length)) }
                    held.append(1) // ignored because complete, but it must not throw: the input is open
                }
            } finally {
                pin.close()
                confirmation.close()
            }
        }

    @Test
    fun `a closed PinInput is a programming error, nothing is created and the lock is released`() =
        runTest {
            val fx = fresh()
            val closed = input(good).also { it.close() }
            input(good).use { open ->
                assertThrows<IllegalStateException> { fx.vault.setup.create(closed, open, true) }
                assertThrows<IllegalStateException> { fx.vault.setup.create(open, closed, true) }
            }
            fx.assertNothingTouched()
            assertFalse(fx.vault.vaultMutex.isLocked)
        }

    @Test
    fun `an IOException from the file store is not special, it is rolled back as Storage IO`() =
        runTest {
            val fx = fresh()
            fx.keys.onWritten = { throw IOException("disk") }

            assertEquals(StorageIo, fx.create())

            fx.assertNothingCreated()
        }

    private companion object {
        const val OTHER_CODE = -5
    }

}
