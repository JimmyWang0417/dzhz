// l10n-ignore-file
package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.ss.KtorSsActivitySite
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.JsonObject

internal suspend fun readAgentActivities(
    accounts: KtorAccounts, epoch: Long, accountId: String, args: JsonObject,
): String = withContext(Dispatchers.IO) {
    if (!accounts.ownsSession(epoch, accountId)) throw StaleSessionOperation()
    val api = SsActivityApi(KtorSsActivitySite(accounts, epoch, interactive = false))
    val text = SsActivityAgentQuery(api).query(
        args["action"].safeStringOrNull().orEmpty(),
        args["keyword"].safeStringOrNull(),
        args["id"].safeStringOrNull(),
        args["order"].safeStringOrNull(),
    )
    if (!accounts.ownsSession(epoch, accountId)) throw StaleSessionOperation()
    text
}

/** 提交已由 ToolApproval 或确认卡确认的第二课堂活动报名 / 取消报名。 */
internal suspend fun writeAgentActivity(
    accounts: KtorAccounts,
    epoch: Long,
    accountId: String,
    action: String,
    id: String,
    isCurrent: () -> Boolean = { true },
    now: () -> LocalDateTime = ::nowOnCampus,
): String = withContext(Dispatchers.IO) {
    val ensureOwner = {
        if (!isCurrent() || !accounts.ownsSession(epoch, accountId)) throw StaleSessionOperation()
    }
    ensureOwner()
    val hd = id.trim().takeIf { it.isNotEmpty() } ?: return@withContext ToolReply.missing("id")
    if (action != "apply" && action != "cancel") return@withContext ToolReply.badValue("action", "apply, cancel")
    val api = SsActivityApi(KtorSsActivitySite(accounts, epoch, interactive = true))
    val text = executeActivityWrite(api, action, hd, ensureOwner, now)
    ensureOwner()
    text
}

private suspend fun executeActivityWrite(
    api: SsActivityApi,
    action: String,
    hd: String,
    ensureOwner: () -> Unit,
    now: () -> LocalDateTime,
): String {
    var applyStarted = false
    return try {
        val detail = api.detail(hd)
        currentCoroutineContext().ensureActive()
        ensureOwner()
        if (action == "apply") {
            executeApply(api, detail, hd, now, ensureOwner) { applyStarted = true }
        } else {
            executeCancel(api, detail, hd, ensureOwner)
        }
    } catch (e: AuthExpiredException) {
        throw e
    } catch (e: Exception) {
        if (e is CancellationException || e is SessionExpiredFailure || e is AccountSwitchedFailure) throw e
        ensureOwner()
        if (applyStarted) unknownApplyOutcome(e.message) else ToolReply.failed(action, e.message)
    }
}

private suspend fun executeApply(
    api: SsActivityApi,
    detail: com.xjtu.toolbox.ss.SsActivityDetail,
    hd: String,
    now: () -> LocalDateTime,
    ensureOwner: () -> Unit,
    onStarted: () -> Unit,
): String {
    detail.applyBlocker(now())?.let { return ToolReply.failed("apply", it) }
    onStarted()
    api.apply(hd) { ensureOwner() }
    val suffix = if (detail.needReview) "; 需审核，结果看 mine" else ""
    return "ok: applied; ${detail.base.title}$suffix"
}

private suspend fun executeCancel(
    api: SsActivityApi,
    detail: com.xjtu.toolbox.ss.SsActivityDetail,
    hd: String,
    ensureOwner: () -> Unit,
): String {
    if (!detail.applied) return ToolReply.failed("cancel", "还没报名")
    if (!detail.canCancel) return ToolReply.failed("cancel", "这个活动不允许取消报名")
    ensureOwner()
    api.cancel(hd)
    return "ok: cancelled; ${detail.base.title}"
}

private fun unknownApplyOutcome(detail: String?): String =
    "error: outcome_unknown; action: apply; message: ${detail?.takeIf { it.isNotBlank() } ?: "提交结果未确认，请先用 mine 核对"}"
