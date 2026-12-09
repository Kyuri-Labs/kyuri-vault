package com.kyuri.vault

import android.content.Context
import com.kyuri.vault.internal.DefaultKyuriVault
import kotlinx.coroutines.flow.StateFlow

/** Entry point of the Kyuri Vault SDK. */
public interface KyuriVault {
    /** Current [VaultState]; always holds a value and replays it to new collectors. */
    public val state: StateFlow<VaultState>

    public companion object {
        /**
         * Creates a [KyuriVault] for the application that owns [context].
         *
         * The skeleton does not use [context] yet; later versions retain only its application context,
         * so passing an activity never leaks it.
         */
        @Suppress("UNUSED_PARAMETER")
        public fun create(context: Context): KyuriVault = DefaultKyuriVault()
    }
}
