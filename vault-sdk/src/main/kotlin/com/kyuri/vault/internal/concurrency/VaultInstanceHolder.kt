package com.kyuri.vault.internal.concurrency

import android.content.Context
import com.kyuri.vault.KyuriVault
import com.kyuri.vault.internal.DefaultKyuriVault

/**
 * Keeps the single [KyuriVault] of the process: two instances would run two lockout counters and
 * two writers of `vault.keys`. Only the application context is retained.
 */
internal object VaultInstanceHolder {
    private val lock = Any()

    @Volatile
    private var instance: KyuriVault? = null

    fun getOrCreate(context: Context): KyuriVault {
        val applicationContext = context.applicationContext
        return getOrCreate { DefaultKyuriVault.create(applicationContext) }
    }

    /** Test seam: lets unit tests supply a factory that never touches Android. */
    fun getOrCreate(factory: () -> KyuriVault): KyuriVault =
        instance ?: synchronized(lock) {
            instance ?: factory().also { instance = it }
        }

    fun resetForTest() {
        synchronized(lock) { instance = null }
    }
}
