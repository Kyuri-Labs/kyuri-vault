package com.kyuri.vault.app

import android.content.Context
import com.kyuri.vault.KyuriVault
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object VaultModule {
    @Provides
    @Singleton
    fun provideKyuriVault(
        @ApplicationContext context: Context,
    ): KyuriVault = KyuriVault.create(context)
}
