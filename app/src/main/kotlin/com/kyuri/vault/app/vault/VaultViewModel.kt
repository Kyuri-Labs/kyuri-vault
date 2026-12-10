package com.kyuri.vault.app.vault

import androidx.lifecycle.ViewModel
import com.kyuri.vault.session.LockReason
import com.kyuri.vault.session.VaultSession
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** Placeholder vault screen logic: the only action is the manual lock (replaced in change 4). */
@HiltViewModel
internal class VaultViewModel @Inject constructor(
    private val session: VaultSession,
) : ViewModel() {
    fun onLock() = session.lock(LockReason.MANUAL)
}
