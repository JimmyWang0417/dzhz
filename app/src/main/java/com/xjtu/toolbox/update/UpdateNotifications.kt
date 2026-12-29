package com.xjtu.toolbox.update

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.R
import com.xjtu.toolbox.notification.AppNotificationChannels
import com.xjtu.toolbox.util.RequestCodes
import java.io.File
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings

/** 更新包下载的三条通知：进度（前台服务用）、已下载、下载中断。后两条共用一个编号。 */
internal object UpdateNotifications {
    const val PROGRESS_ID = 3211
    private const val RESULT_ID = 3212

    /** 结果通知这次有没有真的发出去：没给通知权限时发不出去，不能当成被用户划掉了。 */
    private var resultShown = false

    fun progress(context: Context, state: UpdateDownloads.State?): Notification {
        val running = state as? UpdateDownloads.State.Running
        val percent = running?.percent ?: 0
        return builder(context)
            .setContentTitle(running?.let { AppStrings.current.updateNotifDownloading(it.info.version) } ?: AppStrings.current.updateNotifDownloadingGeneric)
            .setContentText("$percent%")
            .setProgress(100, percent, percent == 0)
            .setContentIntent(openApp(context))
            .addAction(
                0, CommonStrings.current.cancel,
                PendingIntent.getService(
                    context, RequestCodes.UPDATE_DOWNLOAD_CANCEL, UpdateDownloadService.cancelIntent(context),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /** 点了直接到系统安装界面；没有安装权限时由系统自己引导。 */
    fun showReady(context: Context, info: AppUpdateInfo, apk: File) = post(
        context,
        builder(context)
            .setContentTitle(AppStrings.current.updateNotifDownloaded(info.version))
            .setContentText(AppStrings.current.updateNotifTapInstall)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, RequestCodes.UPDATE_INSTALL, AppUpdater.installIntent(context, apk),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .setAutoCancel(true)
            .build(),
    )

    fun showFailed(context: Context, info: AppUpdateInfo) = post(
        context,
        builder(context)
            .setContentTitle(AppStrings.current.updateNotifInterrupted(info.version))
            .setContentText(AppStrings.current.updateNotifTapResume)
            .setContentIntent(
                PendingIntent.getForegroundService(
                    context, RequestCodes.UPDATE_DOWNLOAD_RESUME, UpdateDownloadService.resumeIntent(context, info),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .setAutoCancel(true)
            .build(),
    )

    fun cancelResult(context: Context) {
        resultShown = false
        NotificationManagerCompat.from(context).cancel(RESULT_ID)
    }

    /** 结果通知发出去过、现在不在了：用户点过或划掉了。 */
    fun resultHandled(context: Context): Boolean = resultShown &&
        context.getSystemService(NotificationManager::class.java)?.activeNotifications.orEmpty().none { it.id == RESULT_ID }

    @SuppressLint("MissingPermission")
    private fun post(context: Context, notification: Notification) {
        val manager = NotificationManagerCompat.from(context)
        // 只关了「应用更新」这一类时，发了也不显示、不报错
        val channelOn = manager.getNotificationChannel(AppNotificationChannels.CHANNEL_UPDATE)
            ?.importance != NotificationManager.IMPORTANCE_NONE
        resultShown = manager.areNotificationsEnabled() && channelOn &&
            runCatching { manager.notify(RESULT_ID, notification) }.isSuccess
    }

    private fun builder(context: Context) = NotificationCompat.Builder(context, AppNotificationChannels.CHANNEL_UPDATE)
        .setSmallIcon(R.drawable.ic_notification_app)
        .setOnlyAlertOnce(true)
        .setSilent(true)

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, RequestCodes.UPDATE_DOWNLOAD, MainActivity.internalLaunchIntent(context),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
