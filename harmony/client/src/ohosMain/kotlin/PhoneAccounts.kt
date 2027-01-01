package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.archive.ArchiveScoreReport
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.venue.VenueOrderCache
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
            val cleanup = com.xjtu.toolbox.account.AccountCleanup()
            val suffix = com.xjtu.toolbox.account.AccountContext.suffixFor(account)
            // Local account deletion must not become a remote deletion on the next sync.
            cleanup.step { forgetHarmonySyncHistory() }
            cleanup.step { AccountPreferences.clearSharedKeys(account) }
            cleanup.step { VenueOrderCache.invalidate(account) }
            // Both scoped and pre-partition stores may contain records for other students.
            for (store in listOf(ArchiveScoreReport.KEY + suffix, ArchiveScoreReport.KEY)) {
                cleanup.step { keyValueStore(store).putStringDurably(ArchiveScoreReport.desktopKey(account), null) }
            }
            cleanup.step { com.xjtu.toolbox.profile.StudentInfoCache.publicStore(account).erasePartition() }
            cleanup.step { com.xjtu.toolbox.widget.BalanceCardStore(account).clear() }
            cleanup.step {
                val refreshSuffix = com.xjtu.toolbox.account.AccountContext.scheduleSuffix(account)
                com.xjtu.toolbox.platform.keyValueStore("home_refresh$refreshSuffix", retainCorruptCopy = false).clear()
            }
            cleanup.step { clearPhoneInbox(account) }
            cleanup.step { localReminderReceipts(account).erasePartition() }
            cleanup.step { com.xjtu.toolbox.social.FriendTimetables.clearAccount(account) }
            cleanup.step { com.xjtu.toolbox.notification.ReminderState().clearLmsAccount(account) }
            cleanup.step {
                com.xjtu.toolbox.notification.withExamReminderCacheCleared(account) {
                    com.xjtu.toolbox.schedule.PrivateScheduleStorage.clearAccount(account)
                }
            }
            cleanup.step { clearScheduleBrowse(account) }
            cleanup.step { clearSmartCard(account) }
            cleanup.step { com.xjtu.toolbox.emptyroom.StudySeatStore.clear(account) }
            cleanup.step { com.xjtu.toolbox.platform.keyValueStore("study_seat$suffix").erasePartition() }
            cleanup.step { com.xjtu.toolbox.schedule.CalendarSyncIds.clearAccount(account) }
            cleanup.step { clearProfileAvatarFiles(account) }
            cleanup.step { deleteAgentAccountFiles(account) }
            cleanup.step { agentMemoryStore(account).erasePartition() }
            cleanup.step { com.xjtu.toolbox.agent.SecureAgentConfig().clear(account) }
            cleanup.step { speechPreferences(account).erasePartition() }
            cleanup.step { ocrPreferences(account).erasePartition() }
            cleanup.step { com.xjtu.toolbox.platform.keyValueStore("pidai_tasks$suffix").erasePartition() }
            cleanup.step {
                val budgetSuffix = com.xjtu.toolbox.account.AccountContext.scheduleSuffix(account)
                com.xjtu.toolbox.platform.keyValueStore("pidai_budget$budgetSuffix").erasePartition()
            }
            cleanup.step { com.xjtu.toolbox.agent.PidaiBriefRules.clearAccount(account) }
            cleanup.step { com.xjtu.toolbox.agent.WeeklyReportPreferences.clearAccount(account) }
            cleanup.step { com.xjtu.toolbox.platform.keyValueStore(com.xjtu.toolbox.agent.AgentInsightEngine.STORE + suffix).erasePartition() }
            cleanup.step { clearReportArchives(account) }
            cleanup.step { com.xjtu.toolbox.zyxf.clearDownloadHistory(account) }
            cleanup.step { clearReplayDownloads(account) }
            cleanup.step { com.xjtu.toolbox.library.LibraryLog.clearAccount(account) }
            cleanup.step { com.xjtu.toolbox.util.LmsSubmitLog.clearAccount(account) }
            cleanup.step { textbookDisk(account).clearPartition() }
            cleanup.step { com.xjtu.toolbox.officialservices.clearOfficialServicesCache(account, ::appCacheDirectory) }
            cleanup.step { clearSwipeReminderAccount(account) }
            cleanup.step { com.xjtu.toolbox.notification.TimedReminders.clearAccount(account) }
            cleanup.finish()
        },
    )
}

internal val campusPublicClient get() = com.xjtu.toolbox.auth.ktorCampusPublicClient

internal suspend fun publicRequest(url: String, form: String? = null) =
    campusPublicClient.publicText(url, form)
