package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.inbox.InboxScreen
import com.xjtu.toolbox.inbox.InboxSource
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import kotlinx.datetime.LocalDate

/** 通知、学堂和学业进度共用。保留附带内容，等待用户确认发送。 */
fun sendToPidai(forward: AgentForward, open: (AppRoute) -> Unit, isCurrent: () -> Boolean = { true }) {
    if (!isCurrent()) return
    AgentPendingPrompt.offer(AgentPendingPrompt.Pending(
        forward.text, snapshot = forward.snapshot, draftOnly = true,
        label = forward.label, isCurrent = isCurrent,
    ))
    open(AppRoute.Agent)
}

/** 账号改变时立即丢弃上个账号的学期，缓存未就绪不阻塞收纳。 */
@Composable
fun inboxTermStart(
    account: String?,
    cacheKey: Any?,
    revision: Any? = null,
    rememberCourseNames: Boolean = true,
    cache: () -> ScheduleCacheStore?,
): LocalDate? = key(account, cacheKey) {
    produceState<LocalDate?>(null, revision) {
        value = withContext(Dispatchers.Default) {
            try {
                cache()?.let { ScheduleCache.readCurrentTermSchedule(it, rememberCourseNames)?.start }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }
    }.value
}

@Composable
fun MobileInboxPage(
    source: InboxSource,
    account: String?,
    onBack: () -> Unit,
    open: (AppRoute) -> Unit,
    termStart: LocalDate?,
    isCurrent: () -> Boolean = { true },
) {
    InboxScreen(
        source = source,
        account = account,
        termStart = termStart,
        onBack = onBack,
        onOpen = { id -> if (isCurrent()) appRouteOf(id)?.let(open) },
        onAskPidai = { item ->
            if (isCurrent()) {
                AgentPendingPrompt.offer(AgentPendingPrompt.Pending(
                    "展开说说「${item.title}」", // l10n-ignore — 小岱工具和上下文协议
                    snapshot = "用户从消息收纳里你发的这条消息点进来：\n${item.title}\n${item.body}", // l10n-ignore — 小岱工具和上下文协议
                    isCurrent = isCurrent,
                ))
                open(AppRoute.Agent)
            }
        },
        onForwardToAgent = { sendToPidai(it, open, isCurrent) },
    )
}
