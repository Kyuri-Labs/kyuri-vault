package com.kyuri.vault.internal.concurrency

import android.content.Context
import com.kyuri.vault.KyuriVault
import com.kyuri.vault.VaultConfig
import com.kyuri.vault.internal.DefaultKyuriVault

/**
 * Keeps the single [KyuriVault] of the process: two instances would run two lockout counters and
 * two writers of `vault.keys`. Only the application context is retained. The [VaultConfig] of the first
 * call is stored with the instance and every later call must be equal to it.
 */
internal object VaultInstanceHolder {
    private class Held(val config: VaultConfig, val vault: KyuriVault)

    private val lock = Any()

    @Volatile
    private var held: Held? = null

    fun getOrCreate(context: Context, config: VaultConfig): KyuriVault {
        val applicationContext = context.applicationContext
        return getOrCreate(config) { DefaultKyuriVault.create(applicationContext, config) }
    }

    /** Test seam: default configuration. */
    fun getOrCreate(factory: () -> KyuriVault): KyuriVault = getOrCreate(VaultConfig(), factory)

    /** Test seam: lets unit tests supply a factory that never touches Android. */
    fun getOrCreate(config: VaultConfig, factory: () -> KyuriVault): KyuriVault {
        val current = held ?: synchronized(lock) { held ?: Held(config, factory()).also { held = it } }
        check(current.config == config) { "KyuriVault already created with a different VaultConfig" }
        return current.vault
    }

    fun resetForTest() {
        synchronized(lock) { held = null }
    }
}
