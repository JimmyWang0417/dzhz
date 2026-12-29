package com.xjtu.toolbox.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 系统通知渠道。
 *
 * 通知渠道各司其职：
 * - [CHANNEL_APP]     常规业务通知（余额低 / 新通知 / 新成绩），有声音但不打扰
 * - [CHANNEL_REMINDER] 上课前提醒，高优先级，锁屏可见
 * - [CHANNEL_SILENT]  静默备份通道，LOW importance，不响不弹，纯抽屉里落一条
 * - [CHANNEL_DYNAMIC_SCHEDULE] 动态课程与日程，静默更新同一条通知
 * - [CHANNEL_AGENT]   小岱生成回复期间的前台服务通知
 * - [CHANNEL_STUDY]   小岱督学期间的常驻通知
 * - [CHANNEL_UPDATE]  更新包的下载进度与结果
 *
 * 必须在 [Application.onCreate] 调一次 [ensureChannels]，否则 8.0+ 发通知会被系统丢弃。
 * 调用幂等：重复注册同名 channel 会覆盖，不会泄漏。
 */
object AppNotificationChannels {

    /** 业务通知：余额 / 教务通知 / 新成绩。 */
    const val CHANNEL_APP = "app"

    /** 上课前 15 分钟提醒，HIGH importance + 锁屏可见。 */
    const val CHANNEL_REMINDER = "reminder"

    /** Agent 主动拉新冗余通道，不打扰。 */
    const val CHANNEL_SILENT = "silent"

    /** 动态课程与日程：静默持续展示，独立渠道可随时关闭。 */
    const val CHANNEL_DYNAMIC_SCHEDULE = "dynamic_schedule"

    /** 图书馆座位倒计时：静默持续展示，独立开关与独立渠道。 */
    const val CHANNEL_LIBRARY_COUNTDOWN = "library_countdown"

    /** 小岱生成中：前台服务必须带的那条通知，静默。 */
    const val CHANNEL_AGENT = "agent_generation"
    const val CHANNEL_STUDY = "pidai_study"

    /** 更新包的下载进度与结果，静默。 */
    const val CHANNEL_UPDATE = "app_update"

    /** 启动时建一次。重复调用无副作用。 */
    /** 学堂消息某一组的渠道 id。 */
    fun lmsChannel(groupKey: String) = "lms_$groupKey"

    /** 学堂消息：一个渠道分组，按新站分组各一个渠道，系统设置里能单独关某一类。 */
    private fun ensureLmsChannels(nm: NotificationManager) {
        nm.createNotificationChannelGroup(android.app.NotificationChannelGroup("lms_messages", AppStrings.current.notifGroupLms))
        com.xjtu.toolbox.lms.LmsNotificationGroups.ALL.forEach { group ->
            nm.createNotificationChannel(
                NotificationChannel(lmsChannel(group.key), AppStrings.current.notifChannelLmsName(group.title), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    this.group = "lms_messages"
                    description = AppStrings.current.notifChannelLmsDesc(group.title)
                }
            )
        }
    }

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService<NotificationManager>() ?: return
        ensureLmsChannels(nm)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_STUDY, AppStrings.current.notifChannelStudyName, NotificationManager.IMPORTANCE_LOW).apply {
                description = AppStrings.current.notifChannelStudyDesc
                setShowBadge(false)
                setSound(null, null)
            }
        )

        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_AGENT, AppStrings.current.notifChannelAgentName, NotificationManager.IMPORTANCE_LOW).apply {
                description = AppStrings.current.notifChannelAgentDesc
                setShowBadge(false)
                enableVibration(false)
                enableLights(false)
                setSound(null, null)
            }
        )

        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_UPDATE, AppStrings.current.notifChannelUpdateName, NotificationManager.IMPORTANCE_LOW).apply {
                description = AppStrings.current.notifChannelUpdateDesc
                setShowBadge(false)
                enableVibration(false)
                enableLights(false)
                setSound(null, null)
            }
        )

        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_DYNAMIC_SCHEDULE, AppStrings.current.notifChannelDynamicScheduleName, NotificationManager.IMPORTANCE_LOW).apply {
                description = AppStrings.current.notifChannelDynamicScheduleDesc
                setShowBadge(false)
                enableVibration(false)
                enableLights(false)
                setSound(null, null)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            }
        )

        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_LIBRARY_COUNTDOWN, AppStrings.current.notifChannelLibraryCountdownName, NotificationManager.IMPORTANCE_LOW).apply {
                description = AppStrings.current.notifChannelLibraryCountdownDesc
                setShowBadge(false)
                enableVibration(false)
                enableLights(false)
                setSound(null, null)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            }
        )

        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_APP,
                AppStrings.current.notifChannelBusinessName,
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = AppStrings.current.notifChannelBusinessDesc
                enableLights(true)
                enableVibration(true)
            }
        )

        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_REMINDER,
                AppStrings.current.notifChannelClassName,
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = AppStrings.current.notifChannelClassDesc
                enableLights(true)
                enableVibration(true)
                setShowBadge(true)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
        )

        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SILENT,
                AppStrings.current.notifChannelSilentName,
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = AppStrings.current.notifChannelSilentDesc
                setShowBadge(false)
                enableVibration(false)
                enableLights(false)
            }
        )
    }

    /**
     * 全局通知是否被用户关闭（系统级 / 应用级）。
     * 返回 false 时任何 channel 都发不出去，调用方应降级为 Toast / Snackbar。
     */
    fun areNotificationsEnabled(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()
}
