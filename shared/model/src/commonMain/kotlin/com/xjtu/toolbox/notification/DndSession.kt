package com.xjtu.toolbox.notification

/** 谁在请求勿扰。[key] 是落盘用的名字，不能改。 */
enum class DndOwner(val key: String) {
    /** 上课和在馆。 */
    SCHEDULE("schedule"),

    /** 插件计时。 */
    PLUGIN("plugin_timers"),
}

/** 系统当前的勿扰状态；[ON] 不区分是谁开的，系统不提供这项信息。 */
enum class DndFilter { OFF, ON, UNKNOWN }

enum class DndAction { NONE, ENABLE, RESTORE }

/** 该勿扰的一段时间，含头不含尾。 */
data class DndWindow(val start: Long, val end: Long) {
    operator fun contains(at: Long): Boolean = at in start until end
}

/** 走一步的结果：先存 [session]，再对系统做 [action]；[recheckAt] 为 null 表示不用再查。 */
data class DndStep(val session: DndSession, val action: DndAction = DndAction.NONE, val recheckAt: Long? = null)

/**
 * 一次勿扰会话：从第一个请求进来，到最后一个请求离开。只做判断，不碰系统，由各端执行 [DndStep]。
 *
 * 请求进来后只有四种情形：
 * - 等待（[waiting]）：亮屏延后、别的勿扰正开着、或系统状态未知，到 [DndStep.recheckAt] 再判断；
 * - 已接管（[held]）：本应用切上去了，结束时由本应用还原。此后用户手动关掉，不再重开；
 * - 用户谢绝（[declined]）：等待期间用户亲手关了勿扰，本次会话不再开；
 * - 结束：最后一个请求离开，回到空会话。
 */
data class DndSession(
    val owners: Set<DndOwner> = emptySet(),
    val held: Boolean = false,
    /** 正在进行的上课或在馆时段到何时为止，用来识别漏掉的结束时刻。 */
    val scheduleEnd: Long? = null,
    /** 亮屏最多延后到何时。 */
    val deferUntil: Long? = null,
    /** 切换后还没看到生效，到这时再核对一次。 */
    val verifyAt: Long? = null,
    /** 等待期间看到别的勿扰开着。 */
    val otherDnd: Boolean = false,
    val declined: Boolean = false,
) {
    val waiting: Boolean get() = owners.isNotEmpty() && !held && !declined

    /** [scheduleEnd] 之后隔了一段才有新时段：上一次漏掉了结束，不能沿用它的结果。 */
    fun lapsed(current: List<DndWindow>): Boolean {
        val end = scheduleEnd ?: return false
        return DndOwner.SCHEDULE in owners && current.none { it.start <= end }
    }

    fun request(
        owner: DndOwner,
        nowMs: Long,
        filter: DndFilter,
        screenOn: Boolean,
        scheduleEnd: Long? = this.scheduleEnd,
    ): DndStep {
        // 闹钟复查可能先于系统广播。两种入口都要记住亮屏时关闭其他勿扰的选择。
        val joined = copy(owners = owners + owner, scheduleEnd = scheduleEnd).filterChanged(filter, screenOn)
        return when {
            joined.declined -> DndStep(joined)
            joined.held -> joined.verify(nowMs, filter)
            filter == DndFilter.ON -> DndStep(joined, recheckAt = nowMs + OTHER_DND_RETRY_MS)
            filter == DndFilter.UNKNOWN -> DndStep(joined, recheckAt = nowMs + RETRY_MS)
            // 切上去时部分系统会收起通知栏里的通知，人正看着手机就先缓一缓（#794）。插件计时是用户当场点的，不缓
            screenOn && joined.owners == setOf(DndOwner.SCHEDULE) -> joined.defer(nowMs)
            else -> joined.enable(nowMs)
        }
    }

    fun release(owner: DndOwner): DndStep {
        val left = owners - owner
        return when {
            left.isEmpty() -> DndStep(DndSession(), if (held) DndAction.RESTORE else DndAction.NONE)
            owner == DndOwner.SCHEDULE -> DndStep(copy(owners = left, scheduleEnd = null, deferUntil = null))
            else -> DndStep(copy(owners = left))
        }
    }

    /**
     * 系统勿扰状态变了。等待期间别的勿扰被关掉，而且屏幕亮着，当作用户亲手关的；
     * 熄屏时变的多半是系统规则到点，照常接管。
     */
    fun filterChanged(filter: DndFilter, screenOn: Boolean): DndSession = when {
        held -> if (filter == DndFilter.ON) copy(verifyAt = null) else this
        !waiting -> this
        filter == DndFilter.ON -> copy(otherDnd = true)
        filter == DndFilter.OFF && otherDnd -> copy(otherDnd = false, declined = screenOn)
        else -> this
    }

    /** 截止时间只定一次，之后每次重算都不能再往后推。 */
    private fun defer(nowMs: Long): DndStep {
        val until = minOf(deferUntil ?: Long.MAX_VALUE, nowMs + SCREEN_ON_DEFER_MS)
        return if (nowMs >= until) enable(nowMs)
        else DndStep(copy(deferUntil = until, otherDnd = false), recheckAt = until)
    }

    private fun enable(nowMs: Long): DndStep {
        val verifyAt = nowMs + VERIFY_MS
        val next = copy(held = true, deferUntil = null, otherDnd = false, verifyAt = verifyAt)
        return DndStep(next, DndAction.ENABLE, verifyAt)
    }

    /** 没生效只补切一次；已经生效过的不会走到这里，用户手动关掉就保持关着。 */
    private fun verify(nowMs: Long, filter: DndFilter): DndStep {
        val at = verifyAt ?: return DndStep(this)
        return when {
            filter == DndFilter.ON -> DndStep(copy(verifyAt = null))
            nowMs < at -> DndStep(this, recheckAt = at)
            filter == DndFilter.UNKNOWN -> (nowMs + RETRY_MS).let { DndStep(copy(verifyAt = it), recheckAt = it) }
            else -> DndStep(copy(verifyAt = null), DndAction.ENABLE)
        }
    }

    companion object {
        const val SCREEN_ON_DEFER_MS = 2 * 60_000L
        const val RETRY_MS = 2 * 60_000L
        const val VERIFY_MS = 5_000L

        /** 别的勿扰可能开上一整节课，不必查得太勤；进程活着时系统广播会立刻通知。 */
        const val OTHER_DND_RETRY_MS = 5 * 60_000L
    }
}
