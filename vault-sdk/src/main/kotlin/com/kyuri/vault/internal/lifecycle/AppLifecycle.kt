package com.kyuri.vault.internal.lifecycle

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

/**
 * Where the SDK learns that the whole app went to the background and came back (design D7). It is an interface so
 * unit tests drive [onStart] and [onStop] without Android.
 */
internal interface AppLifecycle {
    /**
     * Starts delivering the callbacks. [onStart] runs when the app becomes visible (before its first frame) and
     * [onStop] when no activity of the app is visible any more. Both run on the thread that delivers them (main).
     * Call this once, on the main thread.
     */
    fun register(onStart: () -> Unit, onStop: () -> Unit)

    /** No source; used where nothing observes the process. */
    object None : AppLifecycle {
        override fun register(onStart: () -> Unit, onStop: () -> Unit) = Unit
    }
}

/**
 * Production source: an observer on `ProcessLifecycleOwner`. [register] must run on the main thread, and it only adds
 * the observer (no disk access). The process owner stops about 700 ms after the last activity stops, and starts
 * right after the first activity's `onStart`, so [AppLifecycle.register]'s `onStart` runs before that activity
 * resumes and draws.
 */
internal object ProcessAppLifecycle : AppLifecycle {
    override fun register(onStart: () -> Unit, onStop: () -> Unit) {
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = onStart()

                override fun onStop(owner: LifecycleOwner) = onStop()
            },
        )
    }
}
