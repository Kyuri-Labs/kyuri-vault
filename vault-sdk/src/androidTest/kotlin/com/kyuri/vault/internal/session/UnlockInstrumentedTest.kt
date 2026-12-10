package com.kyuri.vault.internal.session

import android.content.Context
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.VaultConfig
import com.kyuri.vault.VaultResult
import com.kyuri.vault.VaultState
import com.kyuri.vault.internal.DefaultKyuriVault
import com.kyuri.vault.internal.VaultResources
import com.kyuri.vault.internal.concurrency.VaultClock
import com.kyuri.vault.internal.concurrency.VaultDispatchers
import com.kyuri.vault.internal.crypto.Argon2Kdf
import com.kyuri.vault.internal.crypto.KeyHierarchy
import com.kyuri.vault.internal.keys.KeysFileLimits
import com.kyuri.vault.internal.keys.KeysFileStore
import com.kyuri.vault.internal.keystore.DeviceSecretKey
import com.kyuri.vault.internal.keystore.KeystoreHmacKey
import com.kyuri.vault.internal.lifecycle.ProcessAppLifecycle
import com.kyuri.vault.internal.storage.VaultFiles
import com.kyuri.vault.keypad.PinInput
import com.kyuri.vault.session.UnlockResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A full create, a wrong PIN and an unlock on a device, with the real Keystore, the real Argon2id and real files in a
 * temporary directory. It also measures the unlock time (RNF-18) and asserts a loose bound.
 */
@RunWith(AndroidJUnit4::class)
class UnlockInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val dispatchers = VaultDispatchers.Platform
    private val config = VaultConfig()
    private val good = "385386"
    private val bad = "385395"
    private lateinit var dir: File
    private lateinit var vault: DefaultKyuriVault

    @Before
    fun setUp() {
        dir = File(context.cacheDir, "unlock-test-${System.nanoTime()}").also { it.mkdirs() }
        runBlocking { deleteKeys() }
        vault = DefaultKyuriVault(
            dispatchers = dispatchers,
            clock = VaultClock.System,
            config = config,
            lifecycle = ProcessAppLifecycle,
            resources = {
                val pinKey = DeviceSecretKey(dispatchers)
                VaultResources(
                    keys = KeysFileStore(File(dir, "vault.keys"), KeysFileLimits.from(config.policy), dispatchers),
                    databaseFiles = VaultFiles(File(dir, "kyuri_vault.db"), dispatchers),
                    pinKey = pinKey,
                    attemptsKey = KeystoreHmacKey(KeystoreHmacKey.ATTEMPTS_ALIAS, false, dispatchers),
                    hierarchy = KeyHierarchy(Argon2Kdf(dispatchers), pinKey),
                )
            },
        )
    }

    @After
    fun tearDown() {
        vault.session.lock()
        runBlocking { deleteKeys() }
        dir.deleteRecursively()
    }

    private suspend fun deleteKeys() {
        DeviceSecretKey(dispatchers).delete()
        KeystoreHmacKey(KeystoreHmacKey.ATTEMPTS_ALIAS, false, dispatchers).delete()
    }

    private fun pin(digits: String): PinInput = PinInput(6).also { input -> digits.forEach { input.append(it - '0') } }

    private suspend fun unlock(digits: String): UnlockResult = pin(digits).use { vault.session.unlockWithPin(it) }

    @Test
    fun createThenWrongPinThenCorrectPinUnlocksAndTheUnlockTimeIsReasonable() =
        runBlocking {
            withTimeout(TIMEOUT_MS) { vault.state.first { it != VaultState.Initializing } }
            assertEquals(VaultState.NotCreated, vault.state.value)
            val created = pin(good).use { p -> pin(good).use { c -> vault.setup.create(p, c, true) } }
            assertEquals(VaultResult.Success(Unit), created)
            vault.session.lock()
            assertTrue(vault.state.value is VaultState.Locked)

            assertEquals(UnlockResult.WrongPin(4, null), unlock(bad))
            assertEquals(UnlockResult.Success, unlock(good))
            assertEquals(VaultState.Unlocked, vault.state.value)

            val times = (1..UNLOCKS).map {
                vault.session.lock()
                val start = System.nanoTime()
                assertEquals(UnlockResult.Success, unlock(good))
                (System.nanoTime() - start) / NANOS_PER_MILLI
            }
            val median = times.sorted()[times.size / 2]
            val report = "unlock times ms=$times median=$median ms"
            println("RNF-18 $report")
            instrumentation.sendStatus(0, Bundle().apply { putString("unlock_median_ms", median.toString()) })
            assertTrue("median unlock time too high: $report", median <= MAX_MEDIAN_MS)
        }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val UNLOCKS = 5
        const val NANOS_PER_MILLI = 1_000_000L
        const val MAX_MEDIAN_MS = 5_000L
    }
}
