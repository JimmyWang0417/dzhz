package com.xjtu.toolbox.agent

/** 每轮只看最近一次切换。未选择的应用、回桌面、锁屏都按离开处理。 */
class StudyReminder(private val targets: Set<String>) {
    private enum class Pause { NONE, RECEIVED, AWAITING_RESUME }

    private var foreground: String? = null
    private var pause = Pause.NONE
    private var nextReminderAt = 0L
    private var hideAt = 0L
    private var line = 0

    fun resumed(app: String) {
        pause = Pause.NONE
        if (app != foreground) clearForeground()
        if (app in targets) foreground = app
    }

    fun paused(app: String) {
        // 同包切 Activity 时暂停和恢复可能落在相邻两批。重复暂停不延长等待。
        if (app == foreground && pause == Pause.NONE) pause = Pause.RECEIVED
    }

    fun clearForeground() {
        pause = Pause.NONE
        foreground = null
        hideAt = 0
    }

    fun dismiss() {
        hideAt = 0
    }

    /** 用单调时钟计时。跨应用共用冷却时间，连续切换也只冒头一次。 */
    fun message(nowMs: Long): String? {
        if (pause == Pause.AWAITING_RESUME) clearForeground()
        if (foreground == null) return null
        if (pause == Pause.RECEIVED) {
            // 等下一批确认是否离开。只维持原气泡到原期限，冷却结束也不发新提醒。
            pause = Pause.AWAITING_RESUME
        } else if (nowMs >= nextReminderAt) {
            nextReminderAt = nowMs + 5 * 60_000
            hideAt = nowMs + 5_000
            line = (line + 1) % lines.size
        }
        return if (nowMs < hideAt) lines[line] else null
    }

    companion object {
        internal val lines = listOf(
            "先做完手上那道题？",
            "说好的只看一眼呢？",
            "小岱探头，学习进度如何？",
        )
    }
}
