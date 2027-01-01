package com.xjtu.toolbox.agent

import com.xjtu.toolbox.emptyroom.StudySeat
import com.xjtu.toolbox.emptyroom.StudySeatHooks
import com.xjtu.toolbox.emptyroom.StudySeatRules
import com.xjtu.toolbox.emptyroom.StudySeatStore
import com.xjtu.toolbox.emptyroom.text
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.nowOnCampus

/** 「我坐这儿」现在记的是哪间，放在空教室查询结果的开头；没记时空串。 */
fun agentSeatLine(account: String?): String =
    StudySeatStore.current(account)?.let { "my_seat: ${it.room}（${it.stay.text}）" }.orEmpty()

/**
 * 记下 / 取消「我坐这儿」。工具层经 [AgentToolBase.changeSeat] 调，做完能撤销。
 * 记在 [account] 名下；查课表要等网络，期间切了账号（[current] 为 false）就不写。
 */
suspend fun RoomAgentQueries.changeSeat(
    action: AgentSeatAction,
    room: String?,
    campus: String?,
    account: String?,
    canRemind: Boolean = StudySeatHooks.canRemind(),
    current: () -> Boolean = { true },
    /** 写之前那一刻记着的是哪间。 */
    beforeWrite: (StudySeat?) -> Unit = {},
): String {
    if (action == AgentSeatAction.CLEAR) {
        beforeWrite(StudySeatStore.current(account))
        val seat = StudySeatStore.clear(account) ?: return ToolReply.empty("my_seat")
        return "ok: cleared; room: ${seat.room}"
    }
    if (room.isNullOrBlank()) return ToolReply.missing("room")
    // 找课表和记录用同一个时刻：等结果时过了零点，记下的也是查课表那天
    val now = nowOnCampus()
    val hit = findRoom(room, campus, now)
    val found = hit.room ?: return hit.reply
    checkAgentTurn(current)
    val seat = StudySeatRules.mark(found.name, found.status, now, remind = canRemind)
        ?: return ToolReply.failed("study_seat", "${found.name} 正在上课")
    beforeWrite(StudySeatStore.current(account))
    StudySeatStore.mark(seat, account)
    val until = seat.untilMinute
    val reminder = when {
        until == null -> "none"
        seat.reminded -> "none（离上课不到 ${StudySeatRules.LEAD_MIN} 分钟）"
        canRemind -> minuteOfDayText(until - StudySeatRules.LEAD_MIN)
        else -> "unavailable（这台设备发不了提醒或没给通知权限）"
    }
    return "ok: marked; room: ${seat.room}; ${seat.stay.text}; reminder: $reminder"
}
