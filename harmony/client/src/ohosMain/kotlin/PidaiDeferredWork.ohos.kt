package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.agent.AgentFileSessions
import com.xjtu.toolbox.agent.AgentPushFocus
import com.xjtu.toolbox.agent.CompositeAgentTools
import com.xjtu.toolbox.agent.KtorAgentWire
import com.xjtu.toolbox.agent.KtorDeepSeekWebTools
import com.xjtu.toolbox.agent.KtorPidaiBackgroundRunner
import com.xjtu.toolbox.agent.KtorWechatSearch
import com.xjtu.toolbox.agent.PidaiDeferredPayload
import com.xjtu.toolbox.agent.PidaiTask
import com.xjtu.toolbox.agent.PidaiTaskBudget
import com.xjtu.toolbox.agent.PidaiTaskStore
import com.xjtu.toolbox.agent.SecureAgentConfig
import com.xjtu.toolbox.agent.StoredConversation
import com.xjtu.toolbox.agent.StoredMessage
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.platform.DeferredTask
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.weekdayZh
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.number
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private const val PIDAI_WORK_TIMEOUT_MS = 85_000L

private val pidaiBackgroundClient by lazy {
    HttpClient(toolboxEngine()) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 30_000
            requestTimeoutMillis = 40_000
        }
    }
}

internal fun pidaiDeferredTask(
    accountId: String?,
    tasks: List<PidaiTask> = if (accountId.isNullOrBlank()) emptyList() else PidaiTaskStore.all(accountId),
): DeferredTask = DeferredTask(
    id = PidaiDeferredPayload.WORK_ID,
    name = "pidai_tasks",
    intervalMs = MIN_PERIODIC_WORK_MS,
    enabled = !accountId.isNullOrBlank() && accountId != DEMO_ACCOUNT_ID && tasks.isNotEmpty(),
)

internal suspend fun syncPidaiDeferredSchedule(accountId: String, isCurrent: () -> Boolean): Boolean {
    if (accountId.isBlank() || accountId == DEMO_ACCOUNT_ID || !isCurrent()) return false
    val task = withContext(Dispatchers.IO) { pidaiDeferredTask(accountId) }
    if (!isCurrent()) return false
    return try {
        val result = Host.call(
            "deferredSchedule",
            "",
            encodeDeferredTasks(listOf(task)),
            enqueueWith = { enqueue ->
                mobileAccounts.withIdentityLock { if (isCurrent()) enqueue() }
            },
        )
        result == "ok"
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}

/**
 * 后台执行到点的小岱定时任务：
 * - 只读当前激活账号 ID 与 fail-closed 安全库中的模型配置，绝不加载密码或登录学校系统。
 * - 每日预算最多 [PidaiTaskBudget.DAILY_BUDGET] 次，单次上限 [PIDAI_WORK_TIMEOUT_MS]。
 * - 经共享 [KtorPidaiBackgroundRunner] 运行最多 4 轮只读公开工具调用（公众号/联网搜索），
 *   结果写入「消息收纳」、追加至「推送记录」会话并发出 < 64 KiB 通知负载。
 */
internal suspend fun collectPidaiWork(id: Int): String = withContext(Dispatchers.IO) {
    if (id != PidaiDeferredPayload.WORK_ID) return@withContext ""
    val accounts = AccountStore()
    val owner = accounts.activeAccountId()?.takeIf { it.isNotBlank() && it != DEMO_ACCOUNT_ID } ?: return@withContext ""
    fun current() = accounts.activeAccountId() == owner
    val now = nowOnCampus()
    val dueTasks = PidaiTaskStore.due(now, PidaiTaskStore.all(owner))
    if (dueTasks.isEmpty()) return@withContext ""
    // Fail-closed: if the secure vault cannot be unlocked or read in background, skip silently.
    val config = try {
        SecureAgentConfig().load(owner)
    } catch (_: Exception) {
        null
    } ?: return@withContext ""
    if (!config.isConfigured || !current()) return@withContext ""

    val receipt = currentCoroutineContext()[DeferredReceipt]
    val clickUri = XjtuDeepLink.linkFor(AppRoute.Agent) ?: "xjtu://agent"
    val notices = mutableListOf<PidaiDeferredPayload.Notice>()
    val today = now.date.toString()
    val wire = KtorAgentWire(pidaiBackgroundClient, ::current, callbacks = Dispatchers.Default)
    val wechat = KtorWechatSearch(current = ::current)
    val webTools = config.webSearchKey.takeIf { it.isNotBlank() }?.let {
        KtorDeepSeekWebTools(apiKey = it, localFetch = wechat::readArticle, current = ::current)
    }
    val tools = CompositeAgentTools(wechat, listOfNotNull(webTools))

    try {
        withTimeout(PIDAI_WORK_TIMEOUT_MS) {
            for ((index, task) in dueTasks.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (!current()) break
                val nowMs = Clock.System.now().toEpochMilliseconds()
                PidaiTaskStore.markRun(owner, task.id, nowMs)
                if (!PidaiTaskBudget.take(owner, today)) break

                val (title, body) = KtorPidaiBackgroundRunner.runPublicTask(
                    wire = wire,
                    config = config,
                    today = today,
                    prompt = task.prompt,
                    tools = tools,
                    current = ::current,
                ) ?: continue
                if (!current()) break
                InboxStore.post(
                    InboxItem(
                        id = "pidai:task:${task.id}:$today",
                        category = InboxCategories.PIDAI,
                        source = "小岱",
                        title = title,
                        body = body,
                        time = nowMs,
                        route = AppRoute.Agent.id,
                    ),
                    owner,
                )
                appendPidaiPushLog(owner, title, body, now, nowMs, ::current)
                notices += PidaiDeferredPayload.Notice(
                    id = PidaiDeferredPayload.NOTICE_ID + (index % PidaiDeferredPayload.MAX_NOTICES),
                    title = title,
                    detail = body,
                    clickUri = clickUri,
                )
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Keep partial completed notices without throwing across the native ABI.
    }
    if (!current() || notices.isEmpty()) return@withContext ""
    receipt?.attach?.invoke { _, _ -> current() }
    PidaiDeferredPayload.encode(notices)
}

@OptIn(ExperimentalUuidApi::class)
private fun appendPidaiPushLog(
    owner: String,
    title: String,
    body: String,
    now: LocalDateTime,
    atMs: Long,
    current: () -> Boolean,
) {
    if (!current()) return
    runCatching {
        val hh = now.hour.toString().padStart(2, '0')
        val mm = now.minute.toString().padStart(2, '0')
        val header = "**$title**\n\n_${now.month.number}月${now.day}日 ${weekdayZh(now.dayOfWeek.ordinal + 1)} $hh:$mm · 定时任务_"
        val content = "$header\n\n${body.replace("](", "] (")}"
        val sessions = AgentFileSessions(
            PhoneAgentFiles(owner, current),
            newId = { Uuid.random().toString() },
            storedForm = { it.copy(llmHistory = "[]") },
        )
        val old = sessions.load(AgentPushFocus.SESSION_ID) ?: StoredConversation()
        val updated = old.copy(messages = old.messages + StoredMessage(role = "assistant", content = content, timestamp = atMs))
        sessions.save(AgentPushFocus.SESSION_ID, updated, AgentPushFocus.SESSION_TITLE)
        sessions.rename(AgentPushFocus.SESSION_ID, AgentPushFocus.SESSION_TITLE, lock = true)
        AgentPushFocus.notifyAppended()
    }
}

