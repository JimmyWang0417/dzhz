package com.xjtu.toolbox.campus

import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.ReminderSessions
import com.xjtu.toolbox.auth.readReminderBooking
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.community.BackgroundCommunityReader
import com.xjtu.toolbox.community.CommunityActivity
import com.xjtu.toolbox.community.backgroundCommunityReader
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.lms.LmsNotification
import com.xjtu.toolbox.lms.LmsTodo
import com.xjtu.toolbox.notification.KtorNoticeSource
import com.xjtu.toolbox.notification.NoticeSource
import com.xjtu.toolbox.notification.readReminderSchedule
import com.xjtu.toolbox.notification.reminderBalance
import com.xjtu.toolbox.notification.reminderCompletedHomework
import com.xjtu.toolbox.notification.reminderGrades
import com.xjtu.toolbox.notification.reminderLmsNotifications
import com.xjtu.toolbox.notification.reminderLmsTodos
import com.xjtu.toolbox.notification.reminderTimetable
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ServedSchedule

/**
 * 后台检查用的一份只读会话：和前台的会话分开，用完即关。
 * 不弹验证码、不写回凭据，也只准访问提醒用得到的几个站点（见 `ReminderAccess`）。
 */
class IosReminderReader internal constructor(
    private val owner: String,
    private val session: CampusSession,
) {
    val timetable: JwxtScheduleSource by lazy { session.reminderTimetable() }

    suspend fun schedule(term: String): ServedSchedule = session.readReminderSchedule(owner, timetable, term)

    suspend fun grades(): List<TermScore> = session.reminderGrades()

    /** 余额和近期流水。 */
    suspend fun balance(): Pair<CardInfo, List<Transaction>> = session.reminderBalance()

    suspend fun lmsTodos(): List<LmsTodo> = session.reminderLmsTodos()

    suspend fun completedHomework(courseId: Int): Set<Int> = session.reminderCompletedHomework(courseId)

    suspend fun lmsNotifications(offset: Int, enabled: () -> Boolean): List<LmsNotification> =
        session.reminderLmsNotifications(offset, enabled)

    /** 图书馆的「我的预约」；成功但没有预约时是 `Result.success(null)`。 */
    suspend fun libraryBooking(): Result<MyBookingInfo?> = session.readReminderBooking()
}

/**
 * 静默登一次、读完就关，一轮检查共用同一次登录。
 * 密码被拒过、在冷却期、钥匙串锁着、账号换了都返回 null；要短信验证时抛异常，绝不弹窗，也不重试。
 * [enabled] 变成 false 时，还没发出去的请求不再发。
 */
suspend fun <T> IosCampusSession.readSilently(
    enabled: () -> Boolean = { true },
    block: suspend (IosReminderReader) -> T,
): T? {
    if (!canRefreshSilently()) return null
    return ReminderSessions(vpn = iosWebVpn).read(accountId, { enabled() && isCurrent() }) { session ->
        block(IosReminderReader(accountId, session))
    }
}

/** 后台检查学校通知用；只访问公开网站，不带登录信息。 */
val iosReminderNotices: NoticeSource get() = iosNotices

/** 后台查社区回复用的一次性读取口，绑定打开时登录的 GitHub 账号。 */
class IosCommunityReader internal constructor(private val reader: BackgroundCommunityReader) {
    val login: String get() = reader.login

    fun isCurrent(): Boolean = reader.isCurrent()

    suspend fun activity(): Result<List<CommunityActivity>> = reader.activity()

    fun close() = reader.close()
}

/** 没登录 GitHub 或钥匙串锁着时是 null。 */
fun iosCommunityReader(): IosCommunityReader? =
    backgroundCommunityReader(IosPublicHttp.client.engine)?.let { IosCommunityReader(it) }
