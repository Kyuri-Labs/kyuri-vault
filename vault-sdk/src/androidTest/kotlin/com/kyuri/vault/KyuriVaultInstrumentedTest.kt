package com.kyuri.vault

import android.content.Context
import android.content.ContextWrapper
import android.os.StrictMode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyuri.vault.internal.concurrency.VaultInstanceHolder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KyuriVaultInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext

    @Before
    fun setUp() = VaultInstanceHolder.resetForTest()

    @After
    fun tearDown() = VaultInstanceHolder.resetForTest()

    @Test
    fun createOnMainThreadRaisesNoStrictModeViolation() {
        var failure: Throwable? = null
        instrumentation.runOnMainSync {
            val previous = StrictMode.getThreadPolicy()
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().penaltyDeath().build(),
            )
            try {
                KyuriVault.create(context)
            } catch (e: Throwable) {
                failure = e
            } finally {
                StrictMode.setThreadPolicy(previous)
            }
        }
        assertEquals(null, failure)
    }

    @Test
    fun stateSettlesToNotCreatedOnCleanInstall() {
        // A clean install is assumed: the instrumented app has not created a vault.
        val vault = KyuriVault.create(context)

        val settled =
            runBlocking {
                withTimeout(SETTLE_TIMEOUT_MS) { vault.state.first { it != VaultState.Initializing } }
            }

        assertEquals(VaultState.NotCreated, settled)
    }

    @Test
    fun applicationAndNonApplicationContextsReturnTheSameInstance() {
        // No Activity is available here; a ContextWrapper stands in for a non-application context.
        val wrapper = ContextWrapper(context)

        assertSame(KyuriVault.create(context.applicationContext), KyuriVault.create(wrapper))
    }

    @Test
    fun equalConfigurationReturnsTheSameInstanceAndADifferentOneThrows() {
        val first = KyuriVault.create(context, VaultConfig(databaseName = "kyuri_test.db"))

        assertSame(first, KyuriVault.create(context, VaultConfig(databaseName = "kyuri_test.db")))
        assertThrows(IllegalStateException::class.java) {
            KyuriVault.create(context, VaultConfig(databaseName = "other.db"))
        }
        assertSame(first, KyuriVault.create(context, VaultConfig(databaseName = "kyuri_test.db")))
    }

    private companion object {
        const val SETTLE_TIMEOUT_MS = 5_000L
    }
}
