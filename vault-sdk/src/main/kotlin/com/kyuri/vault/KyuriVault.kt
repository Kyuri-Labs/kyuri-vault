package com.kyuri.vault

import android.content.Context
import com.kyuri.vault.internal.concurrency.VaultInstanceHolder
import kotlinx.coroutines.flow.StateFlow

/** Entry point of the Kyuri Vault SDK. */
public interface KyuriVault {
    /** Current [VaultState]; always holds a value and replays it to new collectors. */
    public val state: StateFlow<VaultState>

    public companion object {
        /**
         * Returns the single [KyuriVault] of this process, creating it on the first call.
         *
         * Main-safe: it does no disk, Keystore or database work on the calling thread; the
         * initial inspection of the device runs in the background and [state] starts as
         * [VaultState.Initializing]. Only `context.applicationContext` is retained, so passing an
         * activity never leaks it, and every call returns the same instance.
         */
        public fun create(context: Context): KyuriVault = VaultInstanceHolder.getOrCreate(context)
    }
}
