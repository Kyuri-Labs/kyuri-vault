package com.kyuri.vault.app.navigation

import com.kyuri.vault.VaultState

/**
 * The first key of the stack for [state]. Two states with the same root key belong to the same
 * top-level screen, so a change between them (for example `Locked` with a new lockout) must not
 * reset the stack. The `when` is exhaustive on purpose: a new state fails compilation.
 */
internal fun rootKeyFor(state: VaultState): AppKey = when (state) {
    VaultState.Initializing -> Splash
    VaultState.NotCreated -> CreateEnterPin
    is VaultState.Locked -> Unlock
    VaultState.Unlocked -> Vault
    is VaultState.Unrecoverable -> Unrecoverable
}

/** The stack to show when the vault enters [state]. */
internal fun backStackFor(state: VaultState): List<AppKey> = listOf(rootKeyFor(state))
