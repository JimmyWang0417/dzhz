package com.xjtu.toolbox.notification

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.R
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.RequestCodes
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 把新教务通知落到系统通知栏。
 *
 * 不绕过用户开关：没授权或渠道被关就直接返回。
 * 多条合成一条 Inbox，避免一次检查刷出一排。
 */
internal object NoticeNotifier {
    const val NOTIFICATION_ID = 3101
    /** 一条通知里最多列几条，打标签也只打这几条。 */
    const val MAX_SHOWN = NoticePresentation.MAX_SHOWN
    const val EXTRA_ASK_TEXT = "extra_ask_pidai_text"
    const val EXTRA_ASK_SNAPSHOT = "extra_ask_pidai_snapshot"
    const val EXTRA_ASK_INBOX_IDS = "extra_ask_pidai_inbox_ids"

    fun canPost(context: Context): Boolean {
        return AppNotificationChannels.areNotificationsEnabled(context) &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    /** [tags] 是 `链接 -> AI 标签`，没有就是不带标签（见 [NoticeAiTagger]）。 */
    fun notifyNew(context: Context, items: List<Notification>, tags: Map<String, String> = emptyMap()) {
        if (!canPost(context)) return
        val batch = NoticePresentation.from(items, tags) ?: return
        // 收起时是短标题；只有一条时展开看完整标题，多条时展开看列表
        val style = batch.fullText?.let { NotificationCompat.BigTextStyle().bigText(it) }
            ?: NotificationCompat.InboxStyle().setSummaryText(batch.text).also { inbox -> batch.lines.forEach(inbox::addLine) }

        // 只有一条时直接打开正文（#138），多条才进通知列表
        val launch = MainActivity.internalLaunchIntent(
            context,
            batch.singleLink?.let { AppRoute.Browser(it).id } ?: AppRoute.Notification.id,
        )
        val pending = PendingIntent.getActivity(
            context,
            RequestCodes.NOTICE_PUSH,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, AppNotificationChannels.CHANNEL_APP)
            .setSmallIcon(R.drawable.ic_notification_app)
            .setContentTitle(batch.title)
            .setContentText(batch.text)
            .setStyle(style)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setNumber(batch.count)
            .setContentIntent(pending)
            .apply {
                if (com.xjtu.toolbox.settings.SettingsStore().agentEnabled) {
                    addAction(R.drawable.ic_notification_notice, AppStrings.current.browserAskPidai, askPidaiIntent(context, batch))
                }
            }
            .build()

        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    /** 走不导出的别名（[DeepLinkRouter.PIDAI_NOTICE_ALIAS]）：只有本应用能发这个 Intent，到了填进小岱输入框。 */
    private fun askPidaiIntent(context: Context, batch: NoticePresentation): PendingIntent {
        val forward = com.xjtu.toolbox.agent.AgentForward.notices(batch.shown)
        val intent = Intent().apply {
            setClassName(context, com.xjtu.toolbox.nav.DeepLinkRouter.PIDAI_NOTICE_ALIAS)
            putExtra(EXTRA_ASK_TEXT, forward.text)
            putExtra(EXTRA_ASK_SNAPSHOT, forward.snapshot)
            putExtra(EXTRA_ASK_INBOX_IDS, batch.inboxIds.toTypedArray())
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            RequestCodes.NOTICE_ASK_PIDAI,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
