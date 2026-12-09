package com.kyuri.vault

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KyuriVaultInstrumentedTest {
    @Test
    fun createdVaultStartsNotCreated() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        val vault = KyuriVault.create(context)

        assertEquals(VaultState.NotCreated, vault.state.value)
    }
}
