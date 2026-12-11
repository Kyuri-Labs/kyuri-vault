package com.kyuri.vault

import android.content.Context
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.internal.concurrency.VaultInstanceHolder
import com.kyuri.vault.keypad.PinKeypad
import com.kyuri.vault.session.VaultSession
import com.kyuri.vault.setup.VaultSetup
import kotlinx.coroutines.flow.StateFlow

/** Entry point of the Kyuri Vault SDK. */
public interface KyuriVault {
    /** Current [VaultState]; always holds a value and replays it to new collectors. */
    public val state: StateFlow<VaultState>

    /** Vault creation and the exit from [VaultState.Unrecoverable]. */
    public val setup: VaultSetup

    /** Source of keypad layouts and [com.kyuri.vault.keypad.PinInput] buffers. */
    public val keypad: PinKeypad

    /** Unlock, lock and the lockout countdown. */
    public val session: VaultSession

    /** Entries: list, search, read, validate, create and delete. Every operation needs an unlocked vault. */
    public val entries: EntryRepository

    public companion object {
        /**
         * Returns the single [KyuriVault] of this process, creating it on the first call.
         *
         * Main-safe: it does no disk, Keystore or database work on the calling thread; the
         * initial inspection of the device runs in the background and [state] starts as
         * [VaultState.Initializing]. Only `context.applicationContext` is retained, so passing an
         * activity never leaks it, and every call returns the same instance.
         *
         * The first call fixes [config] for the process. A later call with an equal configuration (compared
         * structurally) returns the same instance; one with a different configuration throws
         * `IllegalStateException` and leaves the instance unchanged. That exception is a programming error,
         * not a recoverable failure: do not catch it, fix the call site.
         *
         * @throws IllegalStateException if the vault was already created with a different [config].
         */
        public fun create(context: Context, config: VaultConfig = VaultConfig()): KyuriVault =
            VaultInstanceHolder.getOrCreate(context, config)
    }
}
