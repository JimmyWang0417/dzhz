package com.xjtu.toolbox.ios

import androidx.compose.runtime.Stable
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.campus.IosAccounts
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.demo.DemoAccountSettings
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleHost
import kotlinx.coroutines.CoroutineScope

/**
 * 跟着一个账号走的东西，换账号、换连接方式时整个重建，旧的那份连同没跑完的取数一起取消。
 * 演示账号也是一份：[demo] 不为空、[session] 为空，绝不联网。
 */
@Stable
internal class IosWorkspace(
    val accounts: IosAccounts,
    val options: DemoAccountSettings,
    /** 学校会话；演示账号是 null。 */
    val session: IosCampusSession?,
    /** 演示数据；真实账号是 null。 */
    val demo: DemoScheduleHost?,
    /** 活到换账号为止，跨页面的作业（下载、静默刷新）放这里。主线程作用域。 */
    val scope: CoroutineScope,
    /** 设置里改了外观、底栏之后调用。 */
    val refreshAppearance: () -> Unit,
) {
    val accountId: String get() = session?.accountId ?: DEMO_ACCOUNT_ID
    val accountType: AccountType get() = session?.accountType ?: AccountType.UNDERGRADUATE

    /** 学校登记的姓名，只读本机已有的。 */
    val fullName: String
        get() = demo?.student?.name ?: session?.cachedProfile()?.name?.ifBlank { null } ?: nickname.orEmpty()

    /** 一网通办里的姓名，没取到过就是 null。 */
    val nickname: String? get() = accounts.current().active?.takeIf { it.accountId == accountId }?.nickname?.ifBlank { null }

    /** 写本机数据、更新界面之前先看一眼：账号换了就别写了。 */
    fun isCurrent(): Boolean = demo != null || session?.isCurrent() == true

    fun publishIfCurrent(block: () -> Unit) {
        if (session != null) session.publishIfCurrent(block) else if (demo != null) block()
    }

    /** 课表、成绩等按账号分开的缓存。 */
    val cache: ScheduleCacheStore by lazy { demo?.cache(null) ?: iosAccountCache(accountId) }

    /** 日程页的宿主，首页、小组件、提醒也从它这里读课表。 */
    val schedule: ScheduleHost by lazy { demo ?: IosScheduleHost(this) }

    /** 小岱的宿主。 */
    val agent: IosAgentHost by lazy { IosAgentHost(this) }
}

/** 文件名与桌面一致，数据存档按这个名字认。 */
internal const val IOS_SCHEDULE_CACHE_STORE = "schedule_cache"

internal fun iosAccountCache(accountId: String): ScheduleCacheStore =
    KeyValueScheduleCacheStore(iosAccountStore(IOS_SCHEDULE_CACHE_STORE, accountId))
