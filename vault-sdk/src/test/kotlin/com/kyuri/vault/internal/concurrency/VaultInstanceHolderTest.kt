package com.kyuri.vault.internal.concurrency

import com.kyuri.vault.KyuriVault
import com.kyuri.vault.VaultState
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.internal.unusedEntryRepository
import com.kyuri.vault.internal.DefaultPinKeypad
import com.kyuri.vault.internal.UnusedVaultSession
import com.kyuri.vault.internal.UnusedVaultSetup
import com.kyuri.vault.keypad.PinKeypad
import com.kyuri.vault.session.VaultSession
import com.kyuri.vault.setup.VaultSetup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class VaultInstanceHolderTest {
    private class FakeVault : KyuriVault {
        override val state: StateFlow<VaultState> = MutableStateFlow(VaultState.NotCreated)
        override val setup: VaultSetup = UnusedVaultSetup()
        override val keypad: PinKeypad = DefaultPinKeypad(pinLength = 6)
        override val session: VaultSession = UnusedVaultSession()
        override val entries: EntryRepository = unusedEntryRepository()
    }

    @BeforeEach
    fun setUp() = VaultInstanceHolder.resetForTest()

    @AfterEach
    fun tearDown() = VaultInstanceHolder.resetForTest()

    @Test
    fun `two calls return the same instance`() {
        val created = AtomicInteger()
        val factory = { created.incrementAndGet().let { FakeVault() } }

        val first = VaultInstanceHolder.getOrCreate(factory)
        val second = VaultInstanceHolder.getOrCreate(factory)

        assertSame(first, second)
        assertEquals(1, created.get())
    }

    @Test
    fun `resetForTest allows a new instance`() {
        val first = VaultInstanceHolder.getOrCreate { FakeVault() }
        VaultInstanceHolder.resetForTest()

        val second = VaultInstanceHolder.getOrCreate { FakeVault() }

        assertNotSame(first, second)
    }

    @Test
    fun `concurrent first calls create exactly one instance`() {
        val threads = 16
        val created = AtomicInteger()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val results =
                (1..threads).map {
                    pool.submit<KyuriVault> {
                        start.await()
                        VaultInstanceHolder.getOrCreate {
                            created.incrementAndGet()
                            Thread.sleep(20) // widen the race window
                            FakeVault()
                        }
                    }
                }
            start.countDown()
            val instances = results.map { it.get(10, TimeUnit.SECONDS) }

            assertEquals(1, created.get())
            instances.forEach { assertSame(instances.first(), it) }
        } finally {
            pool.shutdownNow()
        }
    }
}
