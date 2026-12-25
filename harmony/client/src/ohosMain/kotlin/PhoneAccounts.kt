package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.webVpnAesCfb128
import com.xjtu.toolbox.auth.publicText
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.platform.clearSessionStores

// Window recreation must not sign out the user or discard their saved tasks.
internal val mobileAccounts by lazy {
    KtorAccounts(
        clearBrowser = { Host.post("reset", "") },
        clearMemory = ::clearSessionStores,
        onOwnerChanged = ::revokeLocalReminders,
        vpn = CampusWebVpnCodec(::webVpnAesCfb128),
        deleteData = { account ->
            com.xjtu.toolbox.profile.StudentInfoCache.publicStore(account).clear()
            com.xjtu.toolbox.widget.BalanceCardStore(account).clear()
            com.xjtu.toolbox.home.HomeRefreshState.clearAccount(account)
            clearPhoneInbox(account)
            com.xjtu.toolbox.social.FriendTimetables.clearAccount(account)
            com.xjtu.toolbox.notification.ReminderState().clearLmsAccount(account)
            com.xjtu.toolbox.notification.withExamReminderCacheCleared(account) {
                com.xjtu.toolbox.schedule.PrivateScheduleStorage.clearAccount(account)
            }
            clearScheduleBrowse(account)
            clearSmartCard(account)
            com.xjtu.toolbox.schedule.CalendarSyncIds.clearAccount(account)
            clearProfileAvatarFiles(account)
            deleteAgentAccountFiles(account)
            agentMemoryStore(account).clear()
            com.xjtu.toolbox.agent.SecureAgentConfig().clear(account)
            speechPreferences(account).clear()
            clearReportArchives(account)
            com.xjtu.toolbox.zyxf.clearDownloadHistory(account)
            clearReplayDownloads(account)
            com.xjtu.toolbox.library.LibraryLog.clearAccount(account)
            com.xjtu.toolbox.util.LmsSubmitLog.clearAccount(account)
            textbookDisk(account).clearPartition()
            clearOfficialServicesCache(account)
        },
    )
}

internal suspend fun publicRequest(url: String, form: String? = null) =
    campusPublicClient.publicText(url, form)
