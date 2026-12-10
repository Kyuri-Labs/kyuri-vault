package com.kyuri.vault.internal

import com.kyuri.vault.keypad.PinInput
import java.lang.ref.WeakReference

/**
 * The `PinInput`s issued by the keypad that the app may still hold open. A lock from `Unlocked` closes them
 * (spec "Memory cleared"), for example a re-authentication input.
 *
 * Inputs are held by weak reference, so tracking never keeps an abandoned input (and its digits) alive; cleared
 * references are pruned on every [track]. The app still owns each input and closes it normally; closing twice is a
 * no-op.
 *
 * [closeAll] closes outside this object's lock. `PinInput.close` waits for an SDK read that holds the input's read
 * lock on another thread; that read only copies the digits and takes no other lock, so the wait is short and cannot
 * form a cycle. It must not be called from inside such a read on the same thread.
 */
internal class OpenInputs {
    private val lock = Any()
    private val issued = ArrayList<WeakReference<PinInput>>()

    /** Remembers [input] and returns it. */
    fun track(input: PinInput): PinInput {
        synchronized(lock) {
            issued.removeAll { it.get() == null }
            issued.add(WeakReference(input))
        }
        return input
    }

    /** Closes every tracked input that is still reachable, and forgets them all. */
    fun closeAll() {
        val snapshot = synchronized(lock) { issued.toList().also { issued.clear() } }
        snapshot.forEach { it.get()?.close() }
    }
}
