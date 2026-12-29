package com.xjtu.toolbox.widget

import android.content.BroadcastReceiver
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 小组件更新逐个执行：连续拖动尺寸时，先读到旧尺寸的那次不会晚于后一次提交、把卡片盖回旧比例。 */
private val widgetUpdates = Dispatchers.IO.limitedParallelism(1)

/**
 * 小组件更新共用的作用域：一次更新失败（跨进程 `updateAppWidget` 出错、冷进程里读加密存储抛异常）
 * 只记日志，不让它变成未捕获异常把整个进程带走；下一次广播照常重画。
 */
private val widgetScope = CoroutineScope(
    widgetUpdates + SupervisorJob() + CoroutineExceptionHandler { _, e -> Log.w("Widget", "小组件更新失败", e) }, // l10n-ignore
)

/**
 * 小组件更新放到 IO 线程做，广播用 [goAsync] 撑到做完。
 *
 * `updateAppWidget` 是跨进程调用，桌面忙时一次能卡上百毫秒；应用一启动系统就会发更新广播，
 * 在主线程做正好卡在启动那几帧上（实测 200ms+）。
 */
internal fun BroadcastReceiver.updateWidgetsAsync(block: () -> Unit) {
    val pending = goAsync()
    widgetScope.launch {
        try {
            block()
        } finally {
            pending.finish()
        }
    }
}

private val latestUpdate = java.util.concurrent.ConcurrentHashMap<String, Long>()
private val updateSeq = java.util.concurrent.atomic.AtomicLong()

/**
 * 同一 [key]（一个小组件实例）只做排在最后的那次：拖动尺寸时桌面连发几十次尺寸变化，
 * 排队中的旧请求轮到时直接跳过，不再每次都重读重画，也不让后面的广播等到超时。
 */
internal fun BroadcastReceiver.updateWidgetLatest(key: String, block: () -> Unit) {
    val mine = updateSeq.incrementAndGet()
    latestUpdate[key] = mine
    updateWidgetsAsync { if (latestUpdate[key] == mine) block() }
}

/**
 * App 自己要求重画（不在广播里）时也排进同一条串行队列：调用方常在主线程（启动、页面回来），
 * 跨进程的 `updateAppWidget` 不该卡在那里，也不和广播触发的更新抢锁。
 */
internal fun launchWidgetUpdate(block: () -> Unit) {
    widgetScope.launch { block() }
}
