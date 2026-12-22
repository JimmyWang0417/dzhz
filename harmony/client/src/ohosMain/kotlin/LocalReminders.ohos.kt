package com.xjtu.toolbox.harmony

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.notification.observeSelfTodoReminders
import com.xjtu.toolbox.notification.notificationIds
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.showBriefMessage

private fun digest(input: String) = casSha256(input.encodeToByteArray()).toHexString()
internal fun localReminderReceipts(account: String?) =
    keyValueStore("local_reminders_" + (account?.let(::digest) ?: "guest"))

internal fun revokeLocalReminders() {
    Host.post("scheduleNoticeCancel", com.xjtu.toolbox.notification.LibraryReminderDeadline.NOTICE_ID.toString())
    Host.post("localReminderSync", "", "[]")
    com.xjtu.toolbox.notification.CampusWatch.entries.flatMap { watch -> watch.kinds.flatMap(watch::notificationIds) }.forEach {
        Host.post("scheduleNoticeCancel", it.toString())
    }
}

internal suspend fun bindLocalReminders(lifecycle: Lifecycle, epoch: Long, account: String?) {
    if (account == DEMO_ACCOUNT_ID) return
    val reported = mutableSetOf<String>()
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        observeSelfTodoReminders(
            account, { localReminderReceipts(account) }, ::digest,
            ownsAccount = {
                AccountContext.switchEpoch == epoch && AccountContext.activeAccountId == account &&
                    (account == null || mobileAccounts.ownsSession(epoch, account))
            },
            locked = { action -> mobileAccounts.withIdentityLock(action) },
            replace = { payload, enqueue -> Host.call("localReminderSync", "", payload, enqueueWith = enqueue) },
            report = { if (reported.add(it)) showBriefMessage(it) },
        )
    }
}
