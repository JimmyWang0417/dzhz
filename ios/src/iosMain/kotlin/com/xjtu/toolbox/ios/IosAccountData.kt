package com.xjtu.toolbox.ios

import com.xjtu.toolbox.account.AccountCleanup
import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.campus.clearIosServiceIcons
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.platform.wipeSecureStore
import com.xjtu.toolbox.schedule.CalendarSyncIds

/**
 * 删除账号时清它留在本机的东西。按账号分的普通偏好由公共层的 [AccountPreferences] 先清过一遍，这里补 iOS 自己加的。
 * 一步失败后面照清，最后抛第一个错误，账号会保留下来让用户再删一次。
 */
internal suspend fun deleteIosAccountData(accountId: String) {
    val cleanup = AccountCleanup()
    // 要在清日历对照表之前：它靠那张表找到日历归谁
    cleanup.step { IosSystem.deleteAccount(accountId) }
    cleanup.step { CalendarSyncIds.clearAccount(accountId) }
    cleanup.step { AccountPreferences.clearSharedKeys(accountId) }
    cleanup.step { iosCustomCourses.deleteByAccount(accountId) }
    cleanup.step { LmsDeadlineCache.clear(accountId) }
    cleanup.step { clearIosStudyData(accountId) }
    cleanup.step { clearIosServiceIcons(accountId) }
    cleanup.step { wipeSecureStore(iosPaymentStore(accountId)) }
    cleanup.step { deleteIosReports(accountId) }
    for (name in listOf(IOS_SCHEDULE_CACHE_STORE, IOS_LIBRARY_STORE, IOS_OFFICIAL_SERVICES_STORE, "score_report")) {
        cleanup.step { iosAccountStore(name, accountId).clear() }
    }
    cleanup.step { com.xjtu.toolbox.venue.VenueOrderCache.invalidate(accountId) }
    cleanup.step { deleteIosAgentFiles(accountId) }
    // 回滚记录里有改动前的对话和课表原文；基线留着的话，下次同步会把「这台删了」当成要从云端删
    cleanup.step { IosSync.forgetHistory() }
    cleanup.finish()
}
