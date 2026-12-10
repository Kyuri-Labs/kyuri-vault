package com.kyuri.vault.app.ui

/**
 * Test tags exposed as resource ids to UiAutomator in the `qa` build type only (design D14), so the minified smoke
 * test finds screens independently of the device language.
 */
internal object TestTags {
    const val SPLASH = "splash"
    const val CREATE_PIN_ENTRY = "create_pin_entry"
    const val ERASE_CONFIRMATION = "erase_confirmation"
    const val PIN_CONFIRM = "pin_confirm"
    const val CREATE_WARNING_ACKNOWLEDGE = "create_warning_acknowledge"
    const val CREATE_WARNING_CREATE = "create_warning_create"
    const val UNLOCK_SCREEN = "unlock_screen"
    const val PIN_ERROR = "pin_error"
    const val VAULT_SCREEN = "vault_screen"
    const val VAULT_LOCK = "vault_lock"

    /** Prefix of the digit keys: the tag of the key showing 7 is `pin_key_7` (language-independent). */
    const val PIN_KEY_PREFIX = "pin_key_"
}
