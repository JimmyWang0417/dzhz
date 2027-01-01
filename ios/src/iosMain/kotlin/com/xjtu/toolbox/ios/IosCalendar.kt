package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.PermissionResult
import com.xjtu.toolbox.platform.SystemPermission
import com.xjtu.toolbox.schedule.CalendarSyncIds
import com.xjtu.toolbox.schedule.SystemCalendarAccess
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.schedule.SystemCalendarPreferences
import com.xjtu.toolbox.schedule.SystemCalendarRow
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.SystemCalendarSource
import com.xjtu.toolbox.schedule.SystemCalendarWriter
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import platform.EventKit.EKAuthorizationStatusFullAccess
import platform.EventKit.EKAuthorizationStatusNotDetermined
import platform.EventKit.EKAuthorizationStatusWriteOnly
import platform.EventKit.EKCalendar
import platform.EventKit.EKEntityType
import platform.EventKit.EKEvent
import platform.EventKit.EKEventStatusCanceled
import platform.EventKit.EKEventStore
import platform.EventKit.EKEventStoreChangedNotification
import platform.EventKit.EKParticipant
import platform.EventKit.EKParticipantStatus
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSProcessInfo
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import kotlin.coroutines.resume
import kotlin.math.roundToLong
import kotlin.time.Instant
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 系统日历（EventKit）：把别的日历里的日程读进来显示，以及把课表写成一个单独的日历。 */
internal object IosCalendar : SystemCalendarAccess {
    private const val TAG = "IosCalendar"

    /** 整个 App 共用一份：每份都要和系统的日历服务连一次，而且各份之间看不到对方没提交的改动。 */
    internal val store = EKEventStore()

    /** 课表写进系统日历：预览、写入、清理、改名、改色都在里面。 */
    val source: SystemCalendarWriter = IosCalendarWriter(store)

    /** 「在日程里显示系统日历」那几个开关，改完首页、日程、小组件都重读。 */
    override val preferences = SystemCalendarPreferences(onChanged = IosSignals::scheduleChanged)

    fun hasPermission(): Boolean = status() == EKAuthorizationStatusFullAccess

    override val permission: SystemPermission = object : SystemPermission {
        override fun granted(): Boolean = hasPermission()

        @Composable
        override fun rememberRequest(): suspend () -> PermissionResult =
            { if (requestPermission()) PermissionResult.Granted else if (canAsk()) PermissionResult.Denied else PermissionResult.Blocked }

        override fun openSettings() = openIosSettings()
    }

    private fun canAsk() = status().let { it == EKAuthorizationStatusNotDetermined || it == EKAuthorizationStatusWriteOnly }

    private fun status(): Long = EKEventStore.authorizationStatusForEntityType(EKEntityType.EKEntityTypeEvent)

    /** 申请完整访问；以前答复过时不弹窗。只读、只写都不够：写之前要先核对原来的日程。 */
    suspend fun requestPermission(): Boolean {
        if (hasPermission()) return true
        if (!canAsk()) return false
        val granted = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val answer: (Boolean, NSError?) -> Unit = { ok, _ -> if (cont.isActive) cont.resume(ok) }
                // iOS 17 起旧接口不再弹窗，直接报错
                if (iosMajorVersion() >= 17) store.requestFullAccessToEventsWithCompletion(answer)
                else store.requestAccessToEntityType(EKEntityType.EKEntityTypeEvent, answer)
            }
        }
        // 授权之前建的 store 里什么都没有，要重读一遍
        if (granted) store.reset()
        return granted
    }

    /** 设备上的全部日历，供用户选哪些要显示。 */
    override suspend fun sources(): List<SystemCalendarSource> = read(emptyList()) {
        calendars().map { SystemCalendarSource(it.calendarIdentifier, it.title.ifBlank { IosStrings.current.commonUnnamedCalendar }, it.source?.title.orEmpty()) }
            .sortedBy { it.account }
    }

    /**
     * [from]..[to] 之间的日程，重复日程由系统按次展开。本应用写进去的课表不再读回来。
     * 没打开、没授权、读失败都返回空表。
     */
    suspend fun events(from: Instant, to: Instant): List<SystemCalendarEvent> {
        if (!preferences.enabled) return emptyList()
        return read(emptyList()) {
            val hidden = preferences.hiddenCalendars
            val shown = calendars().filter { it.calendarIdentifier !in hidden }
            // 传空表等于不限日历，会把全部日程读出来
            if (shown.isEmpty()) return@read emptyList()
            val predicate = store.predicateForEventsWithStartDate(from.toNSDate(), endDate = to.toNSDate(), calendars = shown)
            val rows = store.eventsMatchingPredicate(predicate).filterIsInstance<EKEvent>().mapNotNull(::rowOf)
            SystemCalendarRules.toEvents(rows, deviceZone = TimeZone.currentSystemDefault())
        }
    }

    private suspend fun <T> read(fallback: T, block: () -> T): T {
        if (!hasPermission()) return fallback
        return try {
            withContext(Dispatchers.IO) { block() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "系统日历读取失败", failure) // l10n-ignore
            fallback
        }
    }

    private fun calendars(): List<EKCalendar> =
        store.calendarsForEntityType(EKEntityType.EKEntityTypeEvent).filterIsInstance<EKCalendar>()

    private fun rowOf(event: EKEvent): SystemCalendarRow? {
        val begin = event.startDate?.toEpochMs() ?: return null
        val end = event.endDate?.toEpochMs() ?: begin
        val declined = event.attendees.orEmpty().filterIsInstance<EKParticipant>()
            .any { it.currentUser && it.participantStatus == EKParticipantStatus.EKParticipantStatusDeclined }
        return SystemCalendarRow(
            title = event.title,
            beginMillis = begin,
            // 全天日程的结束是最后一天 23:59:59，公共规则要的是次日 0 点
            endMillis = if (event.allDay) end + 1_000L else end,
            allDay = event.allDay,
            location = event.location,
            calendarName = event.calendar?.title,
            // 自己写的认网址里的标记；从 ICS 文件导进来的，系统把 UID 放在外部编号里
            uid = event.URL?.absoluteString?.takeIf { it.startsWith(IOS_CALENDAR_MARKER) } ?: event.calendarItemExternalIdentifier,
            status = if (event.status == EKEventStatusCanceled) SystemCalendarRules.STATUS_CANCELED else null,
            selfAttendeeStatus = if (declined) SystemCalendarRules.ATTENDEE_STATUS_DECLINED else null,
            eventId = iosStableId(event.calendarItemIdentifier),
        )
    }

    /** 日历库有变化时发一次；收集时才注册监听。 */
    fun changes(): Flow<Unit> = callbackFlow {
        val center = NSNotificationCenter.defaultCenter
        val token = center.addObserverForName(EKEventStoreChangedNotification, `object` = store, queue = null) { _ ->
            trySend(Unit)
        }
        awaitClose { center.removeObserver(token) }
    }

    /** 系统没有公开「打开某一条日程」的接口，只能打开日历应用并翻到那天。要在主线程调。 */
    fun open(event: SystemCalendarEvent): Boolean {
        openInSafari("calshow:${event.begin.toNSDate().timeIntervalSinceReferenceDate.toLong()}")
        return true
    }

    /** 删除账号：忘掉哪个日历是它的。日历本身和里面的日程是用户的，不替他删。 */
    fun forget(accountId: String) {
        CalendarSyncIds.knownNamespace(accountId)?.let(IosCalendarOwners::remove)
    }
}

internal fun Instant.toNSDate(): NSDate = NSDate.dateWithTimeIntervalSince1970(toEpochMilliseconds() / 1000.0)

internal fun NSDate.toEpochMs(): Long = (timeIntervalSince1970 * 1000.0).roundToLong()

/** 系统的主版本号，如 17。 */
internal fun iosMajorVersion(): Int =
    NSProcessInfo.processInfo.operatingSystemVersion.useContents { majorVersion.toInt() }

/**
 * 公共层用长整数当日历、日程的编号，EventKit 给的是字符串：取 64 位 FNV-1a，去掉符号位。
 * 同一个字符串永远得到同一个数，不用另存对照表。
 */
internal fun iosStableId(identifier: String): Long {
    var hash = -3750763034362895579L
    for (ch in identifier) {
        hash = hash xor ch.code.toLong()
        hash *= 1099511628211L
    }
    return (hash and Long.MAX_VALUE).coerceAtLeast(1L)
}
