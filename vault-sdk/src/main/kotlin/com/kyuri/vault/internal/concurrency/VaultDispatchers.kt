// This is the only file allowed to name Dispatchers.Default, Dispatchers.IO and Dispatchers.Main; everything else
// receives a VaultDispatchers so tests can inject a test scheduler.
@file:Suppress("InjectDispatcher")

package com.kyuri.vault.internal.concurrency

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Dispatchers used by the SDK: CPU-bound work on [default], disk, Keystore and database on [io]. [main] is only for
 * registering the process lifecycle observer, which Android requires on the main thread; no other work runs there.
 */
internal interface VaultDispatchers {
    val default: CoroutineDispatcher
    val io: CoroutineDispatcher
    val main: CoroutineDispatcher

    companion object {
        /** Production dispatchers. */
        val Platform: VaultDispatchers =
            object : VaultDispatchers {
                override val default: CoroutineDispatcher = Dispatchers.Default
                override val io: CoroutineDispatcher = Dispatchers.IO
                override val main: CoroutineDispatcher = Dispatchers.Main.immediate
            }
    }
}
