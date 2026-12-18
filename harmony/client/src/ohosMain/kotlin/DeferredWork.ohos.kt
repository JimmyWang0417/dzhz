@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.notification.NoticeHandoff
import com.xjtu.toolbox.notification.NoticePresentation
import com.xjtu.toolbox.notification.NoticeWatchSchedule
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*
import platform.posix.memcpy

private class Run(val id: Int, val owner: Job = Job())
private val runs = MutableStateFlow<Map<Int, Run>>(emptyMap())

@CName("DzhzPrepareDeferred")
fun prepareDeferred(token: Int, id: Int, directory: CPointer<ByteVar>?): Int {
    if (token <= 0 || directory == null || !NoticeWorkIds.contains(id)) return 0
    val path = directory.toKString()
    if (!path.startsWith('/')) return 0
    // Called only in the scheduler extension's separate process, before any store is opened.
    Host.directory = path
    val before = runs.value
    if (token in before || before.values.any { it.id == id }) return 0
    return if (runs.compareAndSet(before, before + (token to Run(id)))) 1 else 0
}

@CName("DzhzCancelDeferred")
fun cancelDeferred(token: Int) {
    runs.value[token]?.owner?.cancel()
    runs.update { it - token }
}

@CName("DzhzRunDeferred")
fun runDeferred(token: Int, out: CPointer<ByteVar>?, capacity: Int): Int {
    val run = runs.value[token] ?: return 0
    if (out == null || capacity <= 0) return 0
    return try {
        val bytes = runBlocking(Dispatchers.Default + run.owner) {
            withTimeout(100_000L) { collectNoticeWork(run.id) }
        }.encodeToByteArray()
        if (bytes.isEmpty() || bytes.size > capacity || !run.owner.isActive) return 0
        bytes.usePinned { memcpy(out, it.addressOf(0), bytes.size.convert()) }
        bytes.size
    } catch (_: Throwable) {
        // No account, document, or server error can cross the native ABI.
        0
    }
}

internal object NoticeWorkIds {
    const val PERIODIC = 1
    const val INITIAL = 2
    fun contains(id: Int) = id == PERIODIC || id == INITIAL
}

private suspend fun collectNoticeWork(id: Int): String {
    val plan = NoticeWatchBinding.plan()
    if (plan == NoticeWatchSchedule.Plan.OFF ||
        (id == NoticeWorkIds.INITIAL && plan != NoticeWatchSchedule.Plan.PERIODIC_AND_INITIAL)) return ""
    // Read only the active row key. Never load a password, initialize a session or request a login.
    val accounts = AccountStore()
    val owner = accounts.activeAccountId()
    fun current() = accounts.activeAccountId() == owner && NoticeWatchSchedule.enabled(NoticeWatchBinding.state)
    var result = ""
    NoticeWatchBinding.refresh(owner, ::current, notifications = null, background = { items ->
        val batch = NoticePresentation.from(items)
        if (batch != null && current()) {
            val target = noticeTarget(batch)
            NoticeHandoff.forOwner(owner).save(target)
            if (current()) {
                result = buildJsonObject {
                    put("id", NoticePresentation.ID)
                    put("body", noticePayload(target))
                }.toString()
            }
        }
    })
    return result
}
