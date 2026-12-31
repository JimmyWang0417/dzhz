package com.xjtu.toolbox.ios

import com.xjtu.toolbox.util.CAMPUS_TIME_ZONE_ID
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlin.concurrent.Volatile
import kotlin.coroutines.resume
import kotlin.time.Clock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.datetime.number
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarIdentifierGregorian
import platform.Foundation.NSDateComponents
import platform.Foundation.NSTimeZone
import platform.Foundation.timeZoneWithName
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusAuthorized
import platform.UserNotifications.UNAuthorizationStatusDenied
import platform.UserNotifications.UNAuthorizationStatusEphemeral
import platform.UserNotifications.UNAuthorizationStatusProvisional
import platform.UserNotifications.UNCalendarNotificationTrigger
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationPresentationOptionBanner
import platform.UserNotifications.UNNotificationPresentationOptionList
import platform.UserNotifications.UNNotificationPresentationOptionSound
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationResponse
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject

/** 一条要交给系统的通知。 */
internal data class IosNotice(
    /** 同一个 id 的后一条会替换前一条。 */
    val id: String,
    val title: String,
    val body: String,
    /** 点开后去哪，`xjtu://…`。 */
    val link: String,
    /** 什么时候弹（毫秒）；null 是现在。 */
    val at: Long? = null,
    /** 通知中心里按它归组。 */
    val thread: String = "",
)

/** 系统通知中心的薄封装：权限、立即发、提前排。可以在任何线程调。 */
internal object IosNotify {
    /** 系统最多替一个 App 留 64 条待发通知，超出的会被直接丢掉。 */
    const val MAX_PLANNED = 60
    private const val PLAN_PREFIX = "plan:"
    private const val LINK = "link"

    private val center: UNUserNotificationCenter get() = UNUserNotificationCenter.currentNotificationCenter()

    // 系统只弱引用 delegate，要自己留着
    private val delegate = NoticeDelegate()

    /** 上一次问到的权限，给不能挂起的地方用。 */
    @Volatile
    var allowed: Boolean = false
        private set

    /** 用户明确拒绝过，再申请也不会弹窗，只能去系统设置里开。 */
    @Volatile
    var denied: Boolean = false
        private set

    fun install() {
        center.delegate = delegate
        center.getNotificationSettingsWithCompletionHandler { settings -> record(settings?.authorizationStatus) }
    }

    private fun record(status: Long?): Boolean {
        denied = status == UNAuthorizationStatusDenied
        allowed = status == UNAuthorizationStatusAuthorized || status == UNAuthorizationStatusProvisional ||
            status == UNAuthorizationStatusEphemeral
        return allowed
    }

    suspend fun refreshStatus(): Boolean = suspendCancellableCoroutine { cont ->
        center.getNotificationSettingsWithCompletionHandler { settings ->
            val result = record(settings?.authorizationStatus)
            if (cont.isActive) cont.resume(result)
        }
    }

    /** 申请通知权限。用户答复过之后系统不再弹窗，直接按已有的答复返回。 */
    suspend fun request(): Boolean {
        if (refreshStatus()) return true
        val granted = suspendCancellableCoroutine<Boolean> { cont ->
            center.requestAuthorizationWithOptions(
                UNAuthorizationOptionAlert or UNAuthorizationOptionSound,
            ) { ok, _ -> if (cont.isActive) cont.resume(ok) }
        }
        refreshStatus()
        return granted
    }

    /** 交给系统；[onResult] 在系统的线程上回来，true 是收下了。 */
    fun add(notice: IosNotice, onResult: ((Boolean) -> Unit)? = null) {
        val content = UNMutableNotificationContent().apply {
            setTitle(notice.title)
            setBody(notice.body)
            setSound(UNNotificationSound.defaultSound)
            setThreadIdentifier(notice.thread)
            setUserInfo(mapOf<Any?, Any?>(LINK to notice.link))
        }
        val trigger = notice.at?.let { UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(componentsOf(it), repeats = false) }
        val request = UNNotificationRequest.requestWithIdentifier(notice.id, content = content, trigger = trigger)
        center.addNotificationRequest(request) { error -> onResult?.invoke(error == null) }
    }

    /** 立即发一条，等系统答复。[publish] 用来包住「账号还是这个才发」。 */
    suspend fun post(notice: IosNotice, publish: (() -> Unit) -> Unit): Boolean = suspendCancellableCoroutine { cont ->
        var handed = false
        publish {
            handed = true
            add(notice) { ok -> if (cont.isActive) cont.resume(ok) }
        }
        if (!handed && cont.isActive) cont.resume(false)
    }

    /**
     * 按时刻而不是倒计时排：手机改了时间、换了时区也还在北京时间的那一刻响。
     * 日历写死公历，用户把系统日历设成佛历、农历时年份才对得上。
     */
    private fun componentsOf(at: Long): NSDateComponents {
        val time = campusDateTimeOf(at)
        return NSDateComponents().apply {
            calendar = NSCalendar.calendarWithIdentifier(NSCalendarIdentifierGregorian)
            timeZone = NSTimeZone.timeZoneWithName(CAMPUS_TIME_ZONE_ID)
            year = time.year.toLong()
            month = time.month.number.toLong()
            day = time.day.toLong()
            hour = time.hour.toLong()
            minute = time.minute.toLong()
            second = time.second.toLong()
        }
    }

    /** 已经排着的那些（只算 [replacePlan] 排的）。 */
    suspend fun plannedIds(): Set<String> = suspendCancellableCoroutine { cont ->
        center.getPendingNotificationRequestsWithCompletionHandler { requests ->
            val ids = requests.orEmpty().filterIsInstance<UNNotificationRequest>().map { it.identifier }
                .filter { it.startsWith(PLAN_PREFIX) }.toSet()
            if (cont.isActive) cont.resume(ids)
        }
    }

    /** 整份换掉排好的提醒：[planned] 里没有的撤掉，其余重排；[keep] 开头的不撤。过了点的、超出系统上限的不排。 */
    fun replacePlan(previous: Set<String>, planned: IosScheduledNotices, keep: List<String> = emptyList()) {
        val soonest = Clock.System.now().toEpochMilliseconds() + 1_000L
        val eligible = planned.notices.filter { (it.at ?: 0L) > soonest }
            .sortedBy { it.at }
            .take(MAX_PLANNED)
        // 编号是「类别:日期:…」，按日期留最近的，给新排的让出名额
        val kept = previous.filter { id -> keep.any { id.startsWith(PLAN_PREFIX + it) } }
            .sortedBy { it.removePrefix(PLAN_PREFIX).substringAfter(':') }
            .take(MAX_PLANNED - eligible.size).toSet()
        val rain = planned.reservationRain
        val recipient = if (rain != null) eligible.indexOfFirst {
            it.thread == "class" && (it.at ?: Long.MAX_VALUE) < rain.validUntil.toEpochMilliseconds()
        } else -1
        val next = eligible.mapIndexed { index, notice ->
            val body = if (index == recipient && rain != null) "${notice.body} · ${rain.text}" else notice.body
            notice.copy(id = PLAN_PREFIX + notice.id, body = body)
        }
        // 马上要响的不重排，原来排着的那条也别撤
        val imminent = planned.notices.filter { (it.at ?: 0L) in (soonest - 1_000L)..soonest }.map { PLAN_PREFIX + it.id }
        val gone = previous - next.map { it.id }.toSet() - imminent.toSet() - kept
        if (gone.isNotEmpty()) center.removePendingNotificationRequestsWithIdentifiers(gone.toList())
        next.forEach { add(it) }
    }

    /** 收掉已经弹出来的提醒（事情已经做完了）。[ids] 与排的时候写的一样。 */
    fun removeDelivered(ids: List<String>) =
        center.removeDeliveredNotificationsWithIdentifiers(ids.map { PLAN_PREFIX + it })

    /** 换账号、退出：待发的、已经弹出来的都撤掉。 */
    fun clearAll() {
        center.removeAllPendingNotificationRequests()
        center.removeAllDeliveredNotifications()
    }

    private class NoticeDelegate : NSObject(), UNUserNotificationCenterDelegateProtocol {
        /** App 开着时也照常显示。 */
        override fun userNotificationCenter(
            center: UNUserNotificationCenter,
            willPresentNotification: UNNotification,
            withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
        ) {
            withCompletionHandler(
                UNNotificationPresentationOptionBanner or UNNotificationPresentationOptionList or UNNotificationPresentationOptionSound,
            )
        }

        override fun userNotificationCenter(
            center: UNUserNotificationCenter,
            didReceiveNotificationResponse: UNNotificationResponse,
            withCompletionHandler: () -> Unit,
        ) {
            val link = didReceiveNotificationResponse.notification.request.content.userInfo[LINK] as? String
            // 只认自己的链接，别的一律只打开 App
            if (link != null && link.startsWith("xjtu://")) IosLinks.offer(link)
            withCompletionHandler()
        }
    }
}
