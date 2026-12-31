package com.xjtu.toolbox.agent

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.util.nowOnCampus
import kotlin.random.Random

/**
 * 智慧社区活动的报名 / 取消报名（[action] 为 apply / cancel）。没有 [confirmed] 时只核对条件、经 [show] 出确认卡，不提交；
 * [confirmed] 只有用户点卡片上的按钮才会带（调度循环会从模型的调用里剥掉它）。
 *
 * [ensureCurrent] 在提交前问一遍，换了账号就抛出，不会替新账号报名。
 */
suspend fun changeAgentActivity(
    api: SsActivityApi,
    action: String,
    id: String?,
    confirmed: Boolean,
    ensureCurrent: () -> Unit,
    show: suspend (ActivityConfirmWidget) -> Unit,
): String {
    val key = id?.trim()?.takeIf { it.isNotEmpty() } ?: return ToolReply.missing("id")
    val detail = api.detail(key)
    val strings = SharedDataStrings.current
    val refusal = when {
        action == "apply" -> detail.applyBlocker(nowOnCampus())
        !detail.applied -> strings.agentActivityNotApplied
        !detail.canCancel -> strings.agentActivityCancelForbidden
        else -> null
    }
    if (refusal != null) return ToolReply.failed(action, refusal)
    if (!confirmed) {
        val note = if (action == "apply" && detail.needReview) strings.agentActivityNeedsReview else ""
        show(ActivityConfirmWidget(
            id = key, action = action, title = detail.base.title, start = detail.base.start, place = detail.place,
            note = note, cardId = Random.nextLong().toULong().toString(36),
        ))
        return ToolReply.CARD_SHOWN + "\ncard_display: activity_confirm; action=$action; user_taps_to_confirm; not_submitted_yet"
    }
    ensureCurrent()
    if (action == "apply") {
        api.apply(key, ensureCurrent)
        return "ok: applied; ${detail.base.title}${if (detail.needReview) "; 需审核，结果看 mine" else ""}" // l10n-ignore
    }
    api.cancel(key)
    return "ok: cancelled; ${detail.base.title}"
}
