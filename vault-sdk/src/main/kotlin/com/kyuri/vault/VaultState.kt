package com.kyuri.vault

/** Lifecycle state of the vault as observed through [KyuriVault.state]. */
public sealed interface VaultState {
    /** Initial value while the SDK inspects the device; no operation is available yet. */
    public data object Initializing : VaultState

    /** No vault has been created on this device yet. */
    public data object NotCreated : VaultState
}
