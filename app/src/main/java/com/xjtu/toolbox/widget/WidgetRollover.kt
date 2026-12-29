package com.xjtu.toolbox.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import java.time.LocalDate

/**
 * 待办、通知小组件按时重画（#1011）。
 *
 * 两者都没有周期刷新（`updatePeriodMillis = 0`），只在数据写入时重画；可显示的「今天 / 明天 / 昨天」
 * 和已过期的待办都跟着日期走，过了零点不重画就一直是前一天的样子。这里约一个非精准闹钟
 * （与课表小组件的兜底闹钟同一种，不要权限），到点给自己的 Provider 发 [ACTION_ROLLOVER]。
 */
internal object WidgetRollover {
    const val ACTION_ROLLOVER = "com.xjtu.toolbox.widget.ACTION_ROLLOVER"

    /** 允许系统推迟的窗口：省电时合批，几分钟的误差对「今天 / 明天」无所谓。 */
    private const val WINDOW_MS = 10 * 60_000L

    /** 北京时间下一个零点。 */
    fun nextMidnight(): Long =
        LocalDate.now(com.xjtu.toolbox.util.CampusZoneId).plusDays(1).atStartOfDay(com.xjtu.toolbox.util.CampusZoneId)
            .toInstant().toEpochMilli()

    fun schedule(context: Context, provider: Class<out AppWidgetProvider>, requestCode: Int, atMillis: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { alarms.setWindow(AlarmManager.RTC, atMillis, WINDOW_MS, intent(context, provider, requestCode)) }
            .onFailure { android.util.Log.w("WidgetRollover", "约小组件刷新失败", it) } // l10n-ignore
    }

    fun cancel(context: Context, provider: Class<out AppWidgetProvider>, requestCode: Int) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        alarms.cancel(intent(context, provider, requestCode))
    }

    private fun intent(context: Context, provider: Class<out AppWidgetProvider>, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, provider).setAction(ACTION_ROLLOVER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
