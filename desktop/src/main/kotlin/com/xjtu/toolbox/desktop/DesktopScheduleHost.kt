package com.xjtu.toolbox.desktop

import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.schedule.ScheduleSourceRouter
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.desktop.notify.DesktopReminders
import com.xjtu.toolbox.emptyroom.publicRoomSource
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsDueCollector
import com.xjtu.toolbox.lms.LmsDueStore
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.schedule.CourseLinkAccess
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.DataCourseLinkAccess
import com.xjtu.toolbox.schedule.DataHolidaySource
import com.xjtu.toolbox.schedule.DataScheduleSession
import com.xjtu.toolbox.schedule.HolidaySource
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCapability
import com.xjtu.toolbox.schedule.ScheduleHost
import com.xjtu.toolbox.schedule.ScheduleLogin
import com.xjtu.toolbox.schedule.ScheduleSession
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** 桌面端的日程页宿主面（见 `ScheduleHost` 与 `ScheduleCapability`）。 */
internal class DesktopScheduleHost(private val auth: DesktopAuth) : ScheduleHost {

    override val honored: Set<ScheduleCapability> = setOf(
        ScheduleCapability.CUSTOM_COURSE_EDIT,
        ScheduleCapability.LMS_LINK,
        // 调课/停课/换教室冒一条气泡：与 Web 同一份写法（`WebScheduleHost.honored` 那一条），
        // 收纳也走同一个 `InboxStore`（桌面首页的收纳卡读的就是它，见 DesktopHome.kt）。
        ScheduleCapability.SCHEDULE_CHANGE_BUBBLE,
        // 详情里「N座」那一格：`publicRoomSource` 直取 CDN 上每日预生成的全校教室表（无需登录）。
        ScheduleCapability.SEAT_COUNT,
        // 「导出日历 (ICS)」：桌面没有分享面板，但**有系统保存框**（`FileDialog`）⇒
        // 那一行菜单真能落到一份 .ics 上（见 shareFile）。不是「等同没有」。
        ScheduleCapability.SHARE_FILE,
        // 课表落地后给首页发信号：桌面现在有首页了（`AppRoute.Main` → `DesktopHomeScreen`），
        // 它盯的版本号就是 `DesktopHomeSignals.scheduleVersion`（见 onScheduleSynced）。
        // WIDGET_REFRESH 不列：这一端没有桌面小组件。课表变更走系统通知（`notify/DesktopSystemTray`
        // + `notify/DesktopReminders`，接在 postScheduleChange 那一格）。
        ScheduleCapability.HOME_SIGNALS,
        // 今日栏「接下来」的作业截止：这一端直接读 `:data` 的 `LmsDueStore`。
        ScheduleCapability.DUE_HOMEWORK,
        // 课表格子上的考勤角标 + 详情里「本次考勤」那一行：同一个考勤站点会话、同一份
        // `AttendanceRecordStore` 落盘（`DataCourseLinkAccess` → `attendanceMarks()`）。
        // 开关跟 App 同一个键、同一个默认值（见 attendanceBadgeEnabled）。
        ScheduleCapability.ATTENDANCE,
    )

    /**
     * 桌面没接的那一档一句（见 [ScheduleHost.gapNotes]）。日程屏上的各档桌面都接上了；
     * WIDGET_REFRESH 在日程屏上没有落点，也不列。
     */
    override val gapNotes: Map<ScheduleCapability, String> = emptyMap()

    /**
     * 「接下来」的作业截止：缓存过了 [com.xjtu.toolbox.lms.LmsDueRefresh.TTL] 就先静默采一轮学堂，再读 `:data` 那份落盘缓存。
     * 桌面没有后台排程，进日程页是唯一的采集时机；学堂登不上（含撞短信验证）只记日志，照旧读缓存。
     */
    override suspend fun dueHomeworks(accountId: String): List<LmsDue> {
        LmsDueCollector.refreshIfStale(
            account = accountId,
            site = { auth.sessionManager.ensureSite(DesktopAuth.LMS_SITE_KEY, silent = true) },
            isCurrent = { AccountContext.activeAccountId == accountId },
        )
        return LmsDueStore.load(accountId)
    }

    override val io: CoroutineDispatcher = Dispatchers.IO
    /** 课表落地之后要通知的事：桌面只有一件 —— 让首页重读一次缓存。（`:app` 那一份还挂着桌面小组件刷新与提醒评估，桌面上没有那两样；桌面真能发的提醒是「课表变更」那一条，它走 [postScheduleChange]，见 `notify/DesktopReminders`。） */
    override fun onScheduleSynced() = DesktopHomeSignals.onScheduleSynced()

    /**
     * 把一份文件交给用户（[ScheduleCapability.SHARE_FILE] 的那一格）：桌面上没有「分享面板」，
     * 但**有系统保存框** —— 所以这一格做的不是「分享」而是「另存为」，结果一样：用户拿到了那份 .ics，
     * 拖进任何日历应用都能导入。取消 = 不算成功（那一行菜单不声称「已导出」）。
     */
    override fun shareFile(content: String, fileName: String, mimeType: String): Boolean {
        val ext = if (mimeType == "text/calendar") "ics" else "txt"
        val name = if (fileName.endsWith(".$ext", ignoreCase = true)) fileName else "$fileName.$ext"
        val strings = DesktopStrings.current
        val saved = DesktopFileDialogs.saveBytes(strings.scheduleExportCalendarTitle, name, content.toByteArray(Charsets.UTF_8))
        val file = saved.getOrNull()
        showFailure(
            when {
                saved.isFailure -> strings.scheduleExportWriteFailed
                file != null -> strings.exportedToPath(file.path)
                else -> strings.scheduleExportCancelled
            },
        )
        return file != null
    }

    /**
     * 教室座位数的取数（见 [ScheduleCapability.SEAT_COUNT]）。
     *
     * 留着**一份实例**：CDN 当天那份全校 JSON 与「教室名 → 座位数」都只活在实例里，
     * 每次新建就等于每点开一次详情都重拉一遍全校数据。
     * 显式不走 CDN 以外的路：这一档在桌面只有 CDN 这一条（直查教务那条要站点会话）。
     */
    private val emptyRoom = publicRoomSource()

    override suspend fun roomSeatCount(location: String): Int? = emptyRoom.seatCount(location)

    /**
     * 调课/停课/换教室：一条收纳消息（与 Web 的 `WebScheduleHost.postScheduleChange` 同一条链），
     * 能弹系统通知就再弹一条（[DesktopReminders.scheduleChanged]）。
     *
     * 两句都只在共享日程页**真判出变更**后才走到这里，所以这里不再判断“该不该提醒”。
     * 通知弹出失败不影响收纳那条 —— 这一端没有托盘（无桌面环境 / 没装托盘宿主）时
     * `notify` 直接返回 false，不抛。
     */
    override fun postScheduleChange(message: String, owner: String?) {
        if (owner.isNullOrBlank() || owner != login.accountId) return
        InboxStore.post(OwnInbox.scheduleChange(message), owner)
        DesktopReminders.scheduleChanged(message)
    }

    /**
     * 考勤角标与详情里「本次考勤」共用的开关：与 `:app` 同一个键、同一个默认值（默认开）。
     *
     * 注：设置页那一行已归桌面画（`DesktopSettingsHost.honoredRows` 里已经列了 SCHEDULE_ATTENDANCE，
     * 不在 `gapNote` 的“桌面没有这些设置”那段里）⇒ 能读也能改。
     */
    override val attendanceBadgeEnabled: Boolean
        get() = desktopSettings.scheduleAttendanceBadge

    override val openWeekViewByDefault: Boolean
        get() = desktopSettings.scheduleOpenWeekView

    override fun cache(accountId: String?): ScheduleCacheStore = desktopAccountCache(accountId)

    override val customCourses: CustomCourseStore =
        KeyValueCustomCourseStore(secureKeyValueStore(CUSTOM_COURSE_STORE))

    /** 桌面把两个可发现的事实接到 `AccountContext` 与登录状态上。 */
    override val login: ScheduleLogin = object : ScheduleLogin {
        override val accountId: String get() = AccountContext.activeAccountId.orEmpty()
        override val studentId: String get() = AccountContext.activeAccountId.orEmpty()
        override val hasCredentials: Boolean get() = auth.loggedIn
    }

    override val session: ScheduleSession = DataScheduleSession(
        manager = { auth.sessionManager },
        credentials = { auth.sessionManager.credentials },
    )

    override val holidays: HolidaySource = DataHolidaySource()

    override val courseLinks: CourseLinkAccess = DataCourseLinkAccess(
        manager = { auth.sessionManager },
        accountType = { AccountContext.activeAccountType },
    )

    companion object {
        /** 课表族缓存的落盘文件（`schedule_cache<账号后缀>`）。 */
        const val SCHEDULE_CACHE_STORE = "schedule_cache"

        /** 自建日程的落盘文件（里面只有 `custom_courses` 这一个键）。 */
        const val CUSTOM_COURSE_STORE = "custom_courses"
    }
}

/**
 * 按账号分文件的 JSON 缓存（`schedule_cache<账号后缀>`）：课表族、教材、成绩、学堂列表等
 * 与 `:app` 的 `DataCache` 同键同格式的数据都落在这里。
 */
internal fun desktopAccountCache(accountId: String?): ScheduleCacheStore =
    KeyValueScheduleCacheStore(
        secureKeyValueStore(accountScopedStoreName(DesktopScheduleHost.SCHEDULE_CACHE_STORE, accountId)),
    )

/** 缺的课表、考试、教材静默补一次；登不上、取不到就留着现有的。不弹登录，也不发短信。返回课表补上没有。 */
internal suspend fun fillDesktopSchedule(auth: DesktopAuth): Boolean = withContext(Dispatchers.IO) {
    val accountId = AccountContext.activeAccountId
    try {
        val site = auth.sessionManager.ensureSite(DesktopAuth.JWXT_SITE_KEY, silent = true)
        ScheduleSourceRouter.ensureCached(
            desktopAccountCache(accountId), JwxtScheduleApi(site), auth.sessionManager, studentId = accountId,
            // 补课表期间切了账号：这份结果（可能已经用新账号会话取的）不写进旧账号缓存
            isCurrent = { AccountContext.activeAccountId == accountId },
        )
        DesktopHomeSignals.onScheduleSynced()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("DesktopSchedule", "补课表缓存失败", e) // l10n-ignore
        false
    }
}
