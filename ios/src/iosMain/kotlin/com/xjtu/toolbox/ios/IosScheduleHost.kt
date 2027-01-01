package com.xjtu.toolbox.ios

import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.schedule.ensureScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.courseLinks
import com.xjtu.toolbox.campus.fetchSchedule
import com.xjtu.toolbox.campus.scheduleChanges
import com.xjtu.toolbox.campus.iosHolidays
import com.xjtu.toolbox.campus.iosRoomTable
import com.xjtu.toolbox.campus.openTeaching
import com.xjtu.toolbox.campus.refreshLmsDue
import com.xjtu.toolbox.campus.reopenTeaching
import com.xjtu.toolbox.campus.timetable
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsDueRefresh
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.schedule.CourseLinkAccess
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.HolidaySource
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCapability
import com.xjtu.toolbox.schedule.ScheduleHost
import com.xjtu.toolbox.schedule.ScheduleLogin
import com.xjtu.toolbox.schedule.ScheduleSession
import com.xjtu.toolbox.schedule.ServedSchedule
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.schedule.SystemCalendarWriter
import kotlin.concurrent.Volatile
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import com.xjtu.toolbox.ios.l10n.IosStrings

/**
 * 自建日程的存储名，与桌面一致，数据存档按它认。所有账号放在一份里，每条自带账号；
 * 删账号时用 `iosCustomCourses.deleteByAccount`。
 */
internal const val IOS_CUSTOM_COURSE_STORE = "custom_courses"

internal val iosCustomCourses: CustomCourseStore by lazy { KeyValueCustomCourseStore(keyValueStore(IOS_CUSTOM_COURSE_STORE)) }

/** 静默查作业截止的节流，与桌面同一份规则；日程宿主重建后接着算。 */
internal val iosDueRefresh = LmsDueRefresh()

/** 静默拉一次学堂待办存下，收纳和提醒跟着更新。失败抛错，旧记录不动。 */
internal suspend fun refreshIosHomework(session: IosCampusSession) = session.refreshLmsDue { saved ->
    InboxStore.setTodos(InboxCategories.LMS, OwnInbox.lmsTodos(saved), session.accountId)
    IosSignals.scheduleChanged()
}

/** 真实账号的日程宿主。演示账号用 `DemoScheduleHost`，不会走到这里。 */
internal class IosScheduleHost(private val workspace: IosWorkspace) : ScheduleHost {
    private val campus: IosCampusSession = requireNotNull(workspace.session) { IosStrings.current.schedHostDemoNoSession }

    /**
     * 只缺「上课自动勿扰」：iOS 不允许应用改勿扰模式，菜单里不出现这一项。
     */
    override val honored: Set<ScheduleCapability> = ScheduleCapability.entries.toSet() - ScheduleCapability.AUTO_DND

    override val io: CoroutineDispatcher = Dispatchers.IO

    override fun captureSession(): () -> Boolean = { campus.isCurrent() }

    override fun enrollYear(): Int? = campus.cachedProfile()?.grade?.takeIf { it > 0 }

    override fun cache(accountId: String?): ScheduleCacheStore =
        if (accountId.isNullOrEmpty() || accountId == workspace.accountId) workspace.cache else iosAccountCache(accountId)

    override val customCourses: CustomCourseStore get() = iosCustomCourses

    override val login: ScheduleLogin = object : ScheduleLogin {
        override val accountId: String get() = campus.accountId
        override val studentId: String get() = campus.accountId

        // 密码在钥匙串里，一直都有；被学校拒过时由下面的静默登录拦住
        override val hasCredentials: Boolean get() = true
    }

    override val session: ScheduleSession = object : ScheduleSession {
        private val timetable by lazy { campus.timetable(interactive = false) }

        /** 登上过一次就一直给取数口：会话过期由它自己续，来回变成 null 会让页面反复重载。 */
        @Volatile private var opened = false

        override val source: JwxtScheduleSource?
            get() {
                if (!campus.isCurrent()) return null
                if (!opened && campus.isSiteReady(LoginType.JWXT)) opened = true
                return if (opened) timetable else null
            }

        override val isLoggedIn: Boolean get() = source != null

        override suspend fun ensureLogin(userInitiated: Boolean): JwxtScheduleSource {
            check(userInitiated || campus.canRefreshSilently()) { IosStrings.current.schedHostNoAutoLogin }
            campus.openTeaching(interactive = userInitiated)
            opened = true
            return timetable
        }

        override suspend fun reAuthenticate(userInitiated: Boolean): JwxtScheduleSource {
            campus.reopenTeaching(interactive = userInitiated)
            opened = true
            return timetable
        }

        override fun changeEvents(termCode: String) = campus.scheduleChanges(termCode)

        override suspend fun fetchSchedule(
            source: JwxtScheduleSource,
            termCode: String,
            userInitiated: Boolean,
        ): ServedSchedule = campus.fetchSchedule(source, termCode, userInitiated)
    }

    override val holidays: HolidaySource get() = iosHolidays

    override val courseLinks: CourseLinkAccess by lazy { campus.courseLinks() }

    private val rooms by lazy { iosRoomTable() }

    override suspend fun roomSeatCount(location: String): Int? = rooms.seatCount(location)

    /** 先静默查一轮学堂再读本机记录；登不上（含要短信验证）只记日志，照旧读上次的。 */
    override suspend fun dueHomeworks(accountId: String): List<LmsDue> {
        if (accountId != campus.accountId) return emptyList()
        iosDueRefresh.ifStale(accountId, allowed = { isOnline() && campus.canRefreshSilently() }) { refreshIosHomework(campus) }
        return LmsDeadlineCache.load(accountId)
    }

    override val attendanceBadgeEnabled: Boolean get() = iosSettings.scheduleAttendanceBadge
    override val openWeekViewByDefault: Boolean get() = iosSettings.scheduleOpenWeekView

    override fun isOnline(): Boolean = IosNetwork.isOnline()

    override fun onScheduleSynced() = IosSignals.scheduleChanged()

    /** 弹系统分享面板，里面有「存储到文件」和其他日历应用。返回 true 只表示已经交给系统。 */
    override fun shareFile(content: String, fileName: String, mimeType: String): Boolean {
        workspace.scope.launch {
            if (!shareIosBytes(fileName, content.encodeToByteArray())) showFailure(IosStrings.current.commonExportFailed)
        }
        return true
    }

    override fun postScheduleChange(message: String, owner: String?) {
        if (owner.isNullOrBlank() || owner != login.accountId) return
        campus.publishIfCurrent {
            InboxStore.post(OwnInbox.scheduleChange(message), campus.accountId)
            IosSystem.notifyScheduleChange(message)
        }
    }

    // ── 系统日历 ──

    override val systemCalendarWriter: SystemCalendarWriter? get() = IosCalendar.source

    override suspend fun systemCalendarEvents(from: Instant, to: Instant): List<SystemCalendarEvent> =
        IosCalendar.events(from, to)

    override fun systemCalendarChanges(): Flow<Unit> = IosCalendar.changes()

    override fun openSystemCalendar(event: SystemCalendarEvent): Boolean = IosCalendar.open(event)

    /** 首页的下一项和小组件也显示系统日历，跟着重读。 */
    override fun onSystemCalendarChanged() = IosSignals.scheduleChanged()
}

/** 缺哪学期（[term] 为空是本学期）的课表就补哪学期；[studentId] 给了才补教材。小岱、手账和首页共用。 */
internal suspend fun ensureIosSchedule(
    workspace: IosWorkspace,
    session: IosCampusSession,
    cache: ScheduleCacheStore = workspace.cache,
    timetable: JwxtScheduleSource = session.timetable(interactive = false),
    term: String? = null,
    studentId: String? = session.accountId,
    isCurrent: () -> Boolean = workspace::isCurrent,
) = ensureScheduleCache(
    cache, timetable, term, studentId, isCurrent,
    fetchCourses = { session.fetchSchedule(timetable, it, userInitiated = false).courses },
    holidays = { workspace.schedule.holidays.peekCached(cache) },
)

/**
 * 换了版本会清掉课表缓存：首页、小组件和提醒要靠它，不等用户进日程页。
 * 静默登录，登不上、取不到就留着现有的。返回 false 表示这次没补上，下次回到首页再试。
 */
internal suspend fun fillIosSchedule(workspace: IosWorkspace): Boolean {
    if (ScheduleCache.isComplete(workspace.cache)) return true
    val session = workspace.session?.takeIf { it.isCurrent() && it.canRefreshSilently() } ?: return false
    return try {
        session.loginSilently(LoginType.JWXT)
        ensureIosSchedule(workspace, session)
        if (workspace.isCurrent()) IosSignals.scheduleChanged()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Log.w("IosSchedule", "补课表缓存失败", failure) // l10n-ignore
        false
    }
}
