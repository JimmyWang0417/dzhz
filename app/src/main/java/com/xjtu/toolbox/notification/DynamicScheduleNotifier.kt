package com.xjtu.toolbox.notification

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.R
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.RequestCodes
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.app.l10n.AppStrings

internal object DynamicScheduleNotifier {
    const val ID = 3206

    fun cancel(context: Context) = NotificationManagerCompat.from(context).cancel(ID)

    fun canPost(context: Context): Boolean = NoticeNotifier.canPost(context) &&
        context.getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(AppNotificationChannels.CHANNEL_DYNAMIC_SCHEDULE)
            ?.importance != NotificationManager.IMPORTANCE_NONE

    fun post(context: Context, plan: DynamicSchedulePlan, nowMs: Long, walkHint: String? = null, rainHint: String? = null) {
        val notification = build(context, plan, nowMs, walkHint, rainHint) ?: return cancel(context)
        if (!canPost(context)) return cancel(context)
        try {
            NotificationManagerCompat.from(context).notify(ID, notification)
        } catch (_: SecurityException) {
            // 系统权限可能在检查和 notify 之间被撤回。
            cancel(context)
        }
    }

    internal fun build(
        context: Context,
        plan: DynamicSchedulePlan,
        nowMs: Long,
        walkHint: String? = null,
        rainHint: String? = null,
    ): Notification? {
        val item = plan.current ?: return null
        if (plan.nextRefreshAt <= nowMs) return null
        val kind = if (item.isAgenda) AppStrings.current.notifKindAgenda else AppStrings.current.notifKindCourse
        val state = if (plan.ongoing) AppStrings.current.notifStateOngoing else AppStrings.current.notifStateNext
        val time = "${minuteOfDayText(item.startMinute)}–${minuteOfDayText(item.endMinute)}"
        val placeAndTime = listOf(time, item.course.location.takeIf { it.isNotBlank() }).filterNotNull().joinToString(" · ")
        val detail = listOfNotNull(walkHint ?: placeAndTime, rainHint).joinToString(" · ")
        val left = AppStrings.current.notifTodayRemaining(plan.coursesLeft, plan.agendasLeft)
        val launch = MainActivity.internalLaunchIntent(context, AppRoute.Schedule.id)
        val pending = PendingIntent.getActivity(
            context, RequestCodes.DYNAMIC_SCHEDULE, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, AppNotificationChannels.CHANNEL_DYNAMIC_SCHEDULE)
            .setSmallIcon(R.drawable.ic_notification_app)
            .setContentTitle("$state$kind · ${item.course.courseName}")
            .setContentText(detail)
            .setSubText(if (plan.ongoing) AppStrings.current.notifCountdownEnd else AppStrings.current.notifCountdownStart)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$detail\n$left"))
            .setWhen(if (plan.ongoing) item.endAt else item.startAt)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setContentIntent(pending)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            // 后台切换被系统推迟时先移除旧卡，避免继续倒数已经开始/结束的安排。
            .setTimeoutAfter(plan.nextRefreshAt - nowMs)
            .build()
    }
}
