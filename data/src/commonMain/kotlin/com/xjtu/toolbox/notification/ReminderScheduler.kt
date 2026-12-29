package com.xjtu.toolbox.notification

import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 进程内的提醒计时器（桌面用；Android 交给 WorkManager）。
 *
 * - 一类提醒一个协程，周期与 Android 的 Worker 一致。
 * - 不补跑：睡眠 / 休眠醒来发现过了很多个周期，也只跑一次，下次从此刻重新算。
 * - 失败退避：一轮抛异常就把下一轮提前到「退避时长」后（10 分钟起翻倍，封顶一个周期）；成功即清零。
 * - [canRun] 为假（不是写者进程、没登录）或 [Task.enabled] 为假时这一轮跳过，计时照走。
 * - 时间与等待都可注入，测试用虚拟时钟。
 */
class ReminderScheduler(
    private val scope: CoroutineScope,
    private val canRun: () -> Boolean,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    class Task(
        val name: String,
        val intervalMs: Long,
        /** 启动后多久跑第一轮。 */
        val firstDelayMs: Long = FIRST_DELAY_MS,
        val enabled: () -> Boolean = { true },
        val run: suspend () -> Unit,
    )

    private var jobs: List<Job> = emptyList()

    /** 重新开始计时（账号切换后也调它）：旧的协程取消，各类从头算。 */
    fun start(tasks: List<Task>) {
        stop()
        jobs = tasks.map { task -> scope.launch { loop(task) } }
    }

    fun stop() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
    }

    private suspend fun loop(task: Task) {
        var failures = 0
        var next = clock() + task.firstDelayMs
        while (scope.isActive) {
            val wait = next - clock()
            if (wait > 0) {
                // 切片等待：系统睡眠醒来后最迟一个切片就发现到点了，而不是再等满整段
                pause(minOf(wait, TICK_MS))
                if (clock() < next) continue
            }
            if (canRun() && task.enabled()) {
                val ok = try {
                    task.run()
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w(TAG, "${task.name} round failed: ${e.message}")
                    false
                }
                failures = if (ok) 0 else failures + 1
            }
            next = clock() + if (failures == 0) task.intervalMs else backoff(failures, task.intervalMs)
        }
    }

    companion object {
        private const val TAG = "ReminderScheduler"
        const val HOUR_MS = 3_600_000L
        const val FIRST_DELAY_MS = 60_000L
        const val BACKOFF_BASE_MS = 600_000L
        private const val TICK_MS = 30_000L

        /** 第 [failures] 次连续失败后的等待：10 分钟、20 分钟、40 分钟……封顶 [capMs]。 */
        fun backoff(failures: Int, capMs: Long): Long =
            (BACKOFF_BASE_MS shl (failures - 1).coerceIn(0, 20)).coerceAtMost(capMs)
    }
}
