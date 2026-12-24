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

internal object DynamicScheduleNotifier {
    const val ID = DYNAMIC_SCHEDULE_NOTIFICATION_ID

    fun cancel(context: Context) = NotificationManagerCompat.from(context).cancel(ID)

    fun canPost(context: Context): Boolean = NoticeNotifier.canPost(context) &&
        context.getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(AppNotificationChannels.CHANNEL_DYNAMIC_SCHEDULE)
            ?.importance != NotificationManager.IMPORTANCE_NONE

    fun post(context: Context, plan: DynamicSchedulePlan, nowMs: Long, walkHint: String? = null) {
        val notification = build(context, plan, nowMs, walkHint) ?: return cancel(context)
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
    ): Notification? {
        val notice = plan.noticeAt(nowMs, walkHint) ?: return null
        val launch = MainActivity.internalLaunchIntent(context, AppRoute.Schedule.id)
        val pending = PendingIntent.getActivity(
            context, RequestCodes.DYNAMIC_SCHEDULE, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, AppNotificationChannels.CHANNEL_DYNAMIC_SCHEDULE)
            .setSmallIcon(R.drawable.ic_notification_app)
            .setContentTitle(notice.title)
            .setContentText(notice.detail)
            .setSubText(notice.countdownLabel)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notice.expandedText))
            .setWhen(notice.targetAt)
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
