package com.xjtu.toolbox.plugin

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/** Single and bulk refreshes share one slot. A saved channel change must run after any stale fetch. */
class SubscriptionRefreshQueue(private val scope: CoroutineScope) {
    private val mutex = Mutex()

    fun submit(afterBetaChange: Boolean = false, refresh: suspend () -> Unit): Job =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (afterBetaChange) {
                mutex.lock()
            } else if (!mutex.tryLock()) {
                return@launch
            }
            try {
                refresh()
            } finally {
                mutex.unlock()
            }
        }
}
