package com.xjtu.toolbox.campus

import com.xjtu.toolbox.notification.CampusWatch
import com.xjtu.toolbox.schedule.MobileScheduleRouter
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.card.CampusCardApi
import com.xjtu.toolbox.jwapp.JwappApi
import com.xjtu.toolbox.lms.LmsApi
import com.xjtu.toolbox.auth.alternateSchedules
import com.xjtu.toolbox.auth.channel
import com.xjtu.toolbox.auth.LoginType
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
import com.xjtu.toolbox.notification.NoticeSource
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
    private fun site(type: LoginType) = session.channel(type, interactive = false)
    private val lms by lazy { LmsApi(site(LoginType.LMS)) }

    val timetable: JwxtScheduleSource by lazy { JwxtScheduleApi(site(LoginType.JWXT)) }

    /** 只读：不写前台的实际来源、调课备注和展示缓存。 */
    suspend fun schedule(term: String): ServedSchedule = MobileScheduleRouter.fetch(
        timetable, term, session.alternateSchedules(allowPrompt = false),
        userInitiated = false, isCurrent = { false }, readOnlyOwner = owner,
    )

    suspend fun grades(): List<TermScore> = JwappApi(site(LoginType.JWAPP)).getGrade()

    /** 余额和近期流水。 */
    suspend fun balance(): Pair<CardInfo, List<Transaction>> {
        val api = CampusCardApi(site(LoginType.CAMPUS_CARD))
        return api.getCardInfo() to api.getTransactions(page = 1, pageSize = CampusWatch.BALANCE_SAMPLE_SIZE).second
    }

    suspend fun lmsTodos(): List<LmsTodo> = lms.getTodos()

    suspend fun completedHomework(courseId: Int): Set<Int> = lms.completedHomework(courseId)

    suspend fun lmsNotifications(offset: Int, enabled: () -> Boolean): List<LmsNotification> =
        lms.getNotifications(offset, enabled = enabled)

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
