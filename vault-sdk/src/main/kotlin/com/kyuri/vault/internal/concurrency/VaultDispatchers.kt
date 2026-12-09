// This is the only file allowed to name Dispatchers.Default and Dispatchers.IO; everything else
// receives a VaultDispatchers so tests can inject a test scheduler.
@file:Suppress("InjectDispatcher")

package com.kyuri.vault.internal.concurrency

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** Dispatchers used by the SDK: CPU-bound work on [default], disk, Keystore and database on [io]. */
internal interface VaultDispatchers {
    val default: CoroutineDispatcher
    val io: CoroutineDispatcher

    companion object {
        /** Production dispatchers. */
        val Platform: VaultDispatchers =
            object : VaultDispatchers {
                override val default: CoroutineDispatcher = Dispatchers.Default
                override val io: CoroutineDispatcher = Dispatchers.IO
            }
    }
}
