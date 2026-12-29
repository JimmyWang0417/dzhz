// l10n-ignore-file (developer demo notification script)
package com.xjtu.toolbox.dev

import android.content.BroadcastReceiver
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.notification.LibraryReminderWorker
import com.xjtu.toolbox.notification.ReminderNotifier
import com.xjtu.toolbox.notification.libraryActionVerb
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard

/** 录屏用的固定内容通知：内容取自演示学生「小岱」，走真实的渠道、图标和按钮。 */
internal enum class DemoNotice(val title: String, val summary: String) {
    CHECK_IN("签到提醒", "带「签到」按钮，点了走一遍签到"),
    RETURN("返座提醒", "暂离后的返座签到"),
    SCHEDULE("课表变动", "点开跳课表"),
    GRADES("出新成绩", "点开跳成绩"),
    LMS("作业快截止", "点开跳思源学堂"),
}

/**
 * 演示模式下的「通知剧本」：点了倒数几秒再弹，留时间切到桌面或锁屏摆好镜头。
 * 只在演示期间能发（[ReminderNotifier] 按 demoScript 放行），退出演示时一并撤掉。
 */
internal object DemoNotificationScript {
    private const val DELAY_MS = 4_000L
    private const val SEAT = "二层 A-012"
    private val main = Handler(Looper.getMainLooper())

    /** 剧本签到通知的轮次：签到、返座共用一条通知，新一轮发出后旧签到流程的延迟回调作废。 */
    private var libraryRun = 0

    fun play(context: Context, notice: DemoNotice) {
        val app = context.applicationContext
        if (!DemoOptions.isActive()) return showBriefMessage("先切到演示账号小岱")
        if (!ReminderNotifier.canPost(app)) return showBriefMessage("先在系统设置里允许通知")
        showBriefMessage("${DELAY_MS / 1000} 秒后弹出，可以切到桌面")
        val generation = DemoOptions.generation
        // 倒数期间退出或重进演示，这一枪作废
        main.postDelayed({ DemoOptions.publishIfCurrent(generation) { post(app, notice) } }, DELAY_MS)
    }

    private fun post(app: Context, notice: DemoNotice) {
        if (notice == DemoNotice.CHECK_IN || notice == DemoNotice.RETURN) libraryRun++
        when (notice) {
            DemoNotice.CHECK_IN -> ReminderNotifier.notifyLibrary(
                app, DEMO_ACCOUNT_ID, LibraryReminderWorker.ACTION_CHECK_IN, SEAT, demoScript = true,
            )
            DemoNotice.RETURN -> ReminderNotifier.notifyLibrary(
                app, DEMO_ACCOUNT_ID, LibraryReminderWorker.ACTION_RETURN, SEAT, demoScript = true,
            )
            DemoNotice.SCHEDULE -> ReminderNotifier.notifyScheduleChange(
                app, "周三 3-4 节「大学物理Ⅱ」改到主楼 B-204", demoScript = true,
            )
            DemoNotice.GRADES -> ReminderNotifier.notifyNewGrades(app, "高等数学Ⅱ 等 2 门出分了", demoScript = true)
            DemoNotice.LMS -> ReminderNotifier.notifyLmsDeadlines(
                app,
                listOf("「线性代数」第 9 次作业 · 今晚 23:59 截止", "「数据结构」实验报告 · 明天 12:00 截止"),
                demoScript = true,
            )
        }
    }

    /** 剧本通知上的「签到」：正在签到 → 签到成功 → 收起，不碰图书馆接口。 */
    fun signIn(context: Context, action: String, mode: String?, pending: BroadcastReceiver.PendingResult) {
        val app = context.applicationContext
        fun show(status: String) = ReminderNotifier.notifyLibrary(
            app, DEMO_ACCOUNT_ID, action, SEAT, status = status, withAction = false, demoScript = true,
        )
        // 只认本次演示会话发出的按钮：退出后再进演示，旧按钮不再生效
        if (!DemoOptions.isActive() || mode != DemoOptions.modeToken) return pending.finish()
        val generation = DemoOptions.generation
        val run = ++libraryRun
        val verb = libraryActionVerb(action)
        show("正在$verb…")
        // 延迟回调只动本轮的剧本通知：退出演示或又发了新一轮签到 / 返座通知就作废，真实提醒不受影响
        fun current(block: () -> Unit) = DemoOptions.publishIfCurrent(generation) { if (run == libraryRun) block() }
        main.postDelayed({ current { show("${verb}成功") } }, 1_500)
        main.postDelayed({
            current { ReminderNotifier.cancelDemoLibrary(app) }
            pending.finish()
        }, 3_300)
    }
}

@Composable
internal fun DemoNotificationScriptCard() {
    val context = LocalContext.current
    SettingsCard {
        if (!DemoOptions.demo) {
            ArrowPreference(title = "通知剧本", summary = "切到演示账号小岱后可用，用于录屏", enabled = false, onClick = {})
        } else DemoNotice.entries.forEach { notice ->
            ArrowPreference(
                title = "演示通知：${notice.title}",
                summary = notice.summary,
                onClick = { DemoNotificationScript.play(context, notice) },
            )
        }
    }
}
