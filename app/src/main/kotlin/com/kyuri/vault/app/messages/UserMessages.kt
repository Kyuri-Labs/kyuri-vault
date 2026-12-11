package com.kyuri.vault.app.messages

import androidx.annotation.StringRes
import com.kyuri.vault.app.R
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One-off notices shown on the Vault screen. The text is a resource, resolved in the UI. */
internal enum class UserMessage(@StringRes val text: Int) {
    /** "Entrada eliminada": posted by the Detail screen after a deletion, shown once the app is back on the list. */
    ENTRY_DELETED(R.string.vault_message_entry_deleted),
}

/**
 * Hand-off of a notice from a screen that is about to close to the Vault screen below it (design D9). Navigation 3
 * has no result API and the notice must survive the pop, so it lives in a Hilt singleton instead of the back stack.
 * It holds a single pending message, never user data.
 *
 * The Vault screen shows the message and then calls [consume], so it appears once: a recomposition, a rotation or a
 * second collector does not show it again.
 */
@Singleton
internal class UserMessages @Inject constructor() {
    private val _pending = MutableStateFlow<UserMessage?>(null)

    /** The message waiting to be shown, or `null`. */
    val pending: StateFlow<UserMessage?> = _pending.asStateFlow()

    /** Leaves [message] for the Vault screen. A newer message replaces an unshown one. */
    fun post(message: UserMessage) {
        _pending.value = message
    }

    /** Clears [message] once it was shown. A different message posted meanwhile is kept. */
    fun consume(message: UserMessage) {
        _pending.compareAndSet(message, null)
    }

    /**
     * Drops whatever is pending. `RootViewModel` calls it whenever the vault leaves `Unlocked`, so a notice that was
     * never shown cannot appear after the next unlock.
     */
    fun clear() {
        _pending.value = null
    }
}
