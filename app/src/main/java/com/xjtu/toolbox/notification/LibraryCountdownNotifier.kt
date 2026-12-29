package com.xjtu.toolbox.notification

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.R
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.library.LibraryBookingTimer
import com.xjtu.toolbox.library.LibraryCountdownKind
import com.xjtu.toolbox.library.LibrarySeatStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.RequestCodes
import com.xjtu.toolbox.util.campusClockText
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 图书馆座位待签到 / 暂离的原生倒计时通知（Chronometer）。
 *
 * 与 [DynamicScheduleScheduler] 完全解耦：使用独立的 SharedPreferences 开关、
 * 独立通知渠道 [AppNotificationChannels.CHANNEL_LIBRARY_COUNTDOWN] 与独立通知 ID [ID]。
 */
internal object LibraryCountdownNotifier {
    const val ID = 3207
    private const val PREFS = "library_countdown_notification"
    private const val KEY_ENABLED = "enabled"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) syncFromStore(context) else cancel(context)
    }

    fun canPost(context: Context): Boolean = NoticeNotifier.canPost(context) &&
        context.getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(AppNotificationChannels.CHANNEL_LIBRARY_COUNTDOWN)
            ?.importance != NotificationManager.IMPORTANCE_NONE

    @Synchronized
    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(ID)
    }

    @Synchronized
    fun syncFromStore(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        account: String? = AccountContext.activeAccountId,
    ) {
        if (DemoOptions.isActive() || account == null || account != AccountContext.activeAccountId) {
            cancel(context)
            return
        }
        val suffix = AccountContext.suffixFor(account)
        sync(context, LibrarySeatStore.loadTimer(context, suffix), nowMs, account = account)
    }

    @Synchronized
    fun sync(
        context: Context,
        timer: LibraryBookingTimer?,
        nowMs: Long = System.currentTimeMillis(),
        account: String? = AccountContext.activeAccountId,
    ) {
        if (account != null && account != AccountContext.activeAccountId) return
        if (!isEnabled(context) || DemoOptions.isActive() || account == null || !canPost(context)) {
            cancel(context)
            return
        }
        val notification = build(context, timer, nowMs) ?: return cancel(context)
        try {
            NotificationManagerCompat.from(context).notify(ID, notification)
        } catch (_: SecurityException) {
            cancel(context)
        }
    }

    internal fun build(
        context: Context,
        timer: LibraryBookingTimer?,
        nowMs: Long,
    ): Notification? {
        val current = timer ?: return null
        val deadline = current.deadlineEpochMs ?: return null
        if (deadline <= nowMs) return null
        val detail = listOfNotNull(
            current.area?.takeIf { it.isNotBlank() },
            AppStrings.current.notifLibDeadlineBefore(campusClockText(deadline)),
        ).joinToString(" · ")
        val launch = MainActivity.internalLaunchIntent(context, AppRoute.Library.id)
        val pending = PendingIntent.getActivity(
            context,
            RequestCodes.LIBRARY_COUNTDOWN,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, AppNotificationChannels.CHANNEL_LIBRARY_COUNTDOWN)
            .setSmallIcon(R.drawable.ic_notification_app)
            .setContentTitle("${current.kind.label} · ${current.seatId}")
            .setContentText(detail)
            .setSubText(if (current.kind == LibraryCountdownKind.CHECK_IN) AppStrings.current.notifLibCountdownCheckin else AppStrings.current.notifLibCountdownReturn)
            .setWhen(deadline)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setContentIntent(pending)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setTimeoutAfter(deadline - nowMs)
            .build()
    }
}
