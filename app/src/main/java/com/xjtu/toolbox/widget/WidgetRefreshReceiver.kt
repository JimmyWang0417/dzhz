package com.xjtu.toolbox.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.ui.PrivateThings

/**
 * 装完新包重画桌面小组件。
 *
 * 系统换包后把小组件重置成初始布局却不发更新，定好的刷新闹钟也随之作废：
 * 课表、校园卡要等 30 分钟一次的周期更新，通知小组件没有周期更新，会一直空到用户打开 App。
 * 桌面此时还没重连小组件服务，立刻推的内容会被它随后的重新加载盖掉（实测十几秒后），
 * 所以 30 秒后再推一次。
 *
 * 本机改时区、改时间也重画一次：小组件内容一律按北京时间算，跨天刷新闹钟是绝对时刻，本不受影响，
 * 但「已结束」标记和更新时刻要按新的此刻重算。
 */
class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED -> return refreshAllWidgets(context)
            Intent.ACTION_MY_PACKAGE_REPLACED -> Unit
            else -> return
        }
        refreshAllWidgets(context)
        WorkManager.getInstance(context).enqueueUniqueWork(
            "widget_refresh_after_update",
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<Delayed>().setInitialDelay(30, TimeUnit.SECONDS).build(),
        )
    }

    class Delayed(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            refreshAllWidgets(applicationContext)
            return Result.success()
        }
    }
}

/** 换包、校时共用一批。课表和校园卡都不再各发一次智能卡广播，刷卡提醒仍要重排。 */
internal fun refreshAllWidgets(
    context: Context,
    syncSwipe: (Context) -> Unit = { com.xjtu.toolbox.notification.SwipeReminders.requestSync(it) },
) {
    requestRefresh(AppStrings.current.widgetRefreshSchedule) {
        ScheduleWidgetUpdater.requestUpdate(context, resetToToday = false, refreshSmartWidget = false)
    }
    requestRefresh(AppStrings.current.widgetRefreshCard) { CampusCardWidgetUpdater.requestUpdate(context, refreshSmartWidget = false) }
    requestRefresh(AppStrings.current.widgetRefreshSmart) { SmartWidgetUpdater.requestUpdate(context) }
    requestRefresh(AppStrings.current.widgetRefreshSwipe) { syncSwipe(context) }
    requestRefresh(AppStrings.current.widgetRefreshNotice) { NoticeWidgetUpdater.requestUpdate(context) }
    requestRefresh(AppStrings.current.widgetRefreshTodo) { TodoWidgetUpdater.requestUpdate(context) }
}

/** 应用启动时接一次：「隐藏余额和成绩」在设置页、小岱里改，或者由导入、同步带来，桌面小组件都马上跟着变。 */
internal fun followHiddenAmounts(context: Context) {
    PrivateThings.onHidesAmountsChanged = { refreshAmountWidgets(context) }
}

/** 重画会显示金额的小组件：校园卡、叠放、智能卡片。只重画，不联网。 */
private fun refreshAmountWidgets(context: Context) {
    requestRefresh(AppStrings.current.widgetRefreshCard) { CampusCardWidgetUpdater.requestUpdate(context, refreshSmartWidget = false) }
    requestRefresh(AppStrings.current.widgetRefreshSmart) { SmartWidgetUpdater.requestUpdate(context, redrawOnly = true) }
}

// 单个组件发不出广播时，同批其他组件和提醒仍需刷新。
private inline fun requestRefresh(name: String, request: () -> Unit) {
    try {
        request()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w("WidgetRefresh", "${name}刷新请求失败", error) // l10n-ignore
    }
}
