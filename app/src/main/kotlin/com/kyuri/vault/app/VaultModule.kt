package com.kyuri.vault.app

import android.content.Context
import com.kyuri.vault.KyuriVault
import com.kyuri.vault.VaultState
import com.kyuri.vault.entries.EntryRepository
import com.kyuri.vault.keypad.PinKeypad
import com.kyuri.vault.session.VaultSession
import com.kyuri.vault.setup.VaultSetup
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow

@Module
@InstallIn(SingletonComponent::class)
object VaultModule {
    @Provides
    @Singleton
    fun provideKyuriVault(
        @ApplicationContext context: Context,
    ): KyuriVault = KyuriVault.create(context)

    // ViewModels depend on the narrow piece of the SDK they use, so JVM tests can fake it without
    // implementing the whole KyuriVault interface.
    @Provides
    fun provideVaultState(vault: KyuriVault): StateFlow<VaultState> = vault.state

    @Provides
    fun provideVaultSetup(vault: KyuriVault): VaultSetup = vault.setup

    @Provides
    fun providePinKeypad(vault: KyuriVault): PinKeypad = vault.keypad

    @Provides
    fun provideVaultSession(vault: KyuriVault): VaultSession = vault.session

    @Provides
    fun provideEntryRepository(vault: KyuriVault): EntryRepository = vault.entries
}
