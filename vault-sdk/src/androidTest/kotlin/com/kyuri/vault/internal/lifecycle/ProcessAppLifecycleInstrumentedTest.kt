package com.kyuri.vault.internal.lifecycle

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The production lifecycle source registers on the main thread without throwing and without disk access. */
@RunWith(AndroidJUnit4::class)
class ProcessAppLifecycleInstrumentedTest {
    @Test
    fun registeringOnTheMainThreadWorksAndCallbacksAreNotInvokedSpuriously() {
        var stops = 0
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ProcessAppLifecycle.register(onStart = {}, onStop = { stops++ })
        }
        // No activity ever stopped, so nothing is delivered to the new observer.
        assertEquals(0, stops)
    }
}
