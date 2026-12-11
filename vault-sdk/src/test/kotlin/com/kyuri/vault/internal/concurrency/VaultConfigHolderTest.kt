package com.kyuri.vault.internal.concurrency

import com.kyuri.vault.KyuriVault
import com.kyuri.vault.VaultConfig
import com.kyuri.vault.VaultState
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.internal.unusedEntryRepository
import com.kyuri.vault.internal.DefaultPinKeypad
import com.kyuri.vault.internal.UnusedVaultSession
import com.kyuri.vault.internal.UnusedVaultSetup
import com.kyuri.vault.keypad.PinKeypad
import com.kyuri.vault.session.VaultSession
import com.kyuri.vault.setup.VaultSetup
import com.kyuri.vault.policy.KdfParams
import com.kyuri.vault.policy.SecurityPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/** Scenarios of the `sdk-boundary` requirement "Fixed vault configuration". */
class VaultConfigHolderTest {
    private class FakeVault : KyuriVault {
        override val state: StateFlow<VaultState> = MutableStateFlow(VaultState.NotCreated)
        override val setup: VaultSetup = UnusedVaultSetup()
        override val keypad: PinKeypad = DefaultPinKeypad(pinLength = 6)
        override val session: VaultSession = UnusedVaultSession()
        override val entries: EntryRepository = unusedEntryRepository()
    }

    private val mismatchMessage = "KyuriVault already created with a different VaultConfig"

    @BeforeEach
    fun setUp() = VaultInstanceHolder.resetForTest()

    @AfterEach
    fun tearDown() = VaultInstanceHolder.resetForTest()

    @Test
    fun `same configuration returns the same instance`() {
        val created = AtomicInteger()
        val factory = { created.incrementAndGet().let { FakeVault() } }

        val first = VaultInstanceHolder.getOrCreate(VaultConfig(), factory)
        val second = VaultInstanceHolder.getOrCreate(VaultConfig(), factory)

        assertSame(first, second)
        assertEquals(1, created.get())
    }

    @Test
    fun `equal but distinct configuration objects return the same instance`() {
        val firstConfig = VaultConfig(SecurityPolicy(), "kyuri_vault.db")
        val secondConfig = VaultConfig(SecurityPolicy(), "kyuri_vault.db")

        val first = VaultInstanceHolder.getOrCreate(firstConfig) { FakeVault() }
        val second = VaultInstanceHolder.getOrCreate(secondConfig) { FakeVault() }

        assertSame(first, second)
    }

    @Test
    fun `default configuration equals an explicit default`() {
        val first = VaultInstanceHolder.getOrCreate { FakeVault() }

        val explicit = VaultConfig(SecurityPolicy.DEFAULT, "kyuri_vault.db")

        assertSame(first, VaultInstanceHolder.getOrCreate(explicit) { FakeVault() })
    }

    @Test
    fun `different configuration throws and leaves the first instance unchanged`() {
        val first = VaultInstanceHolder.getOrCreate(VaultConfig()) { FakeVault() }
        val created = AtomicInteger()

        val error =
            assertThrows(IllegalStateException::class.java) {
                VaultInstanceHolder.getOrCreate(VaultConfig(databaseName = "other.db")) {
                    created.incrementAndGet()
                    FakeVault()
                }
            }

        assertEquals(mismatchMessage, error.message)
        assertEquals(0, created.get(), "a rejected call must not build a vault")
        assertSame(first, VaultInstanceHolder.getOrCreate(VaultConfig()) { FakeVault() })
    }

    @Test
    fun `only the database name differs`() {
        VaultInstanceHolder.getOrCreate(VaultConfig(databaseName = "a.db")) { FakeVault() }

        assertThrows(IllegalStateException::class.java) {
            VaultInstanceHolder.getOrCreate(VaultConfig(databaseName = "b.db")) { FakeVault() }
        }
    }

    @Test
    fun `only one lockout wait differs`() {
        VaultInstanceHolder.getOrCreate(VaultConfig()) { FakeVault() }
        val longerFirstWait = SecurityPolicy.DEFAULT.lockoutSchedule.let { listOf(it[0] + 1.seconds) + it.drop(1) }

        assertThrows(IllegalStateException::class.java) {
            val config = VaultConfig(SecurityPolicy(lockoutSchedule = longerFirstWait))
            VaultInstanceHolder.getOrCreate(config) { FakeVault() }
        }
    }

    @Test
    fun `only the nested kdf iterations differ`() {
        VaultInstanceHolder.getOrCreate(VaultConfig()) { FakeVault() }

        assertThrows(IllegalStateException::class.java) {
            VaultInstanceHolder.getOrCreate(VaultConfig(SecurityPolicy(kdf = KdfParams(65_536, 4, 1)))) { FakeVault() }
        }
    }

    @Test
    fun `the error message names no configuration value`() {
        VaultInstanceHolder.getOrCreate(VaultConfig(databaseName = "secret-first.db")) { FakeVault() }

        val error =
            assertThrows(IllegalStateException::class.java) {
                VaultInstanceHolder.getOrCreate(VaultConfig(databaseName = "secret-second.db")) { FakeVault() }
            }

        assertEquals(mismatchMessage, error.message)
    }

    @Test
    fun `resetForTest forgets the stored configuration`() {
        VaultInstanceHolder.getOrCreate(VaultConfig(databaseName = "a.db")) { FakeVault() }
        VaultInstanceHolder.resetForTest()

        VaultInstanceHolder.getOrCreate(VaultConfig(databaseName = "b.db")) { FakeVault() }
    }
}
