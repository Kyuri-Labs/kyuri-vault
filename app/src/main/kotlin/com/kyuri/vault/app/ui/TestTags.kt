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
    const val VAULT_SEARCH = "vault_search"
    const val VAULT_CREATE = "vault_create"
    const val VAULT_EMPTY = "vault_empty"
    const val VAULT_EMPTY_CREATE = "vault_empty_create"
    const val VAULT_NO_RESULTS = "vault_no_results"
    const val VAULT_CLEAR_FILTERS = "vault_clear_filters"
    const val VAULT_READ_FAILED = "vault_read_failed"
    const val VAULT_FILTERS = "vault_filters"
    const val VAULT_LIST = "vault_list"
    const val VAULT_ITEM = "vault_item"
    const val ENTRY_CREATE_SCREEN = "entry_create_screen"
    const val ENTRY_DETAIL_SCREEN = "entry_detail_screen"
    const val ENTRY_DETAIL_BACK = "entry_detail_back"
    const val ENTRY_DETAIL_NAME = "entry_detail_name"
    const val ENTRY_DETAIL_TYPE = "entry_detail_type"
    const val ENTRY_DETAIL_MODIFIED = "entry_detail_modified"
    const val ENTRY_DETAIL_DELETE = "entry_detail_delete"
    const val ENTRY_DETAIL_DELETE_ERROR = "entry_detail_delete_error"
    const val ENTRY_DETAIL_DELETE_CONFIRM = "entry_detail_delete_confirm"
    const val ENTRY_DETAIL_DELETE_CANCEL = "entry_detail_delete_cancel"
    const val ENTRY_DETAIL_LOAD_FAILED = "entry_detail_load_failed"
    const val ENTRY_DETAIL_RETRY = "entry_detail_retry"

    /** Prefix of the field boxes of the Detail screen: `entry_detail_field_password`. */
    const val ENTRY_DETAIL_FIELD_PREFIX = "entry_detail_field_"
    const val ENTRY_FORM_BACK = "entry_form_back"
    const val ENTRY_FORM_NAME = "entry_form_name"
    const val ENTRY_FORM_USERNAME = "entry_form_username"
    const val ENTRY_FORM_PASSWORD = "entry_form_password"
    const val ENTRY_FORM_HOLDER = "entry_form_holder"
    const val ENTRY_FORM_CARD_NUMBER = "entry_form_card_number"
    const val ENTRY_FORM_EXPIRY = "entry_form_expiry"
    const val ENTRY_FORM_CVV = "entry_form_cvv"
    const val ENTRY_FORM_WIFI_PASSWORD = "entry_form_wifi_password"
    const val ENTRY_FORM_NOTE_CONTENT = "entry_form_note_content"
    const val ENTRY_FORM_NOTE_COUNTER = "entry_form_note_counter"
    const val ENTRY_FORM_SAVE = "entry_form_save"
    const val ENTRY_FORM_SAVE_ERROR = "entry_form_save_error"
    const val ENTRY_FORM_DISCARD_CONFIRM = "entry_form_discard_confirm"
    const val ENTRY_FORM_DISCARD_DISMISS = "entry_form_discard_dismiss"

    /** Prefix of the type tiles of the Register screen: `entry_form_type_CARD`. */
    const val ENTRY_FORM_BODY = "entry_form_body"
    const val ENTRY_FORM_TYPE_PREFIX = "entry_form_type_"

    /** Prefix of the Wi-Fi security tiles of the Register screen: `entry_form_security_WPA2`. */
    const val ENTRY_FORM_SECURITY_PREFIX = "entry_form_security_"

    /** Prefix of the digit keys: the tag of the key showing 7 is `pin_key_7` (language-independent). */
    const val PIN_KEY_PREFIX = "pin_key_"
}
