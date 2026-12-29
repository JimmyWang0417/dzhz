package com.xjtu.toolbox.schedule

import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.restoreIfNeeded
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.data.DataCache
import kotlinx.coroutines.runBlocking

/**
 * 本机缓存里的本学期日程（[TermAgenda]）：桌面小组件、智能卡片、首页磁贴、屁岱首屏共用这一份读法。
 * 只读磁盘与 Room，不联网；在后台线程调。拿不到返回 null。
 */
internal object LocalAgenda {
    /**
     * [withCustom] = false 时不碰 Room（主线程上要立刻出结果的地方用，比如点一下屁岱出的闲话），
     * 自建日程不算在内。
     * [rememberCourseNames] = false 时不把课程名记进当前账号的「见过的课」，后台顺手读一眼的地方用。
     */
    fun load(context: Context, withCustom: Boolean = true, rememberCourseNames: Boolean = true): TermAgenda? = runCatching {
        AccountContext.restoreIfNeeded()
        // 账号只读一次：缓存和自建日程必须是同一个账号的，读两次可能正好跨过一次切号
        val account = AccountContext.activeAccountId
        val cache = DataCache(context, account)
        runBlocking {
            TermAgenda.load(
                cache = cache,
                custom = if (withCustom) RoomCustomCourseStore(AppDatabase.getInstance(context).customCourseDao()) else null,
                accountId = account,
                holidays = HolidayApi.peekCached(cache),
                rememberCourseNames = rememberCourseNames,
            )
        }
    }.onFailure { com.xjtu.toolbox.platform.Log.w("LocalAgenda", "load failed", it) }.getOrNull()
}
