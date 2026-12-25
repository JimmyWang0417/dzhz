package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.agent.AgentAnthropicFormat
import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.agent.AgentResponsesFormat
import com.xjtu.toolbox.agent.KtorAgentWire
import com.xjtu.toolbox.agent.KtorDeepSeekWebTools
import com.xjtu.toolbox.agent.KtorWechatSearch
import com.xjtu.toolbox.agent.PidaiDeferredPayload
import com.xjtu.toolbox.agent.PidaiTask
import com.xjtu.toolbox.agent.PidaiTaskBudget
import com.xjtu.toolbox.agent.PidaiTaskStore
import com.xjtu.toolbox.agent.SecureAgentConfig
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.platform.DeferredTask
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.safeStringOrNull
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

private const val PIDAI_WORK_TIMEOUT_MS = 85_000L
private const val PIDAI_SYSTEM_PROMPT =
    "你是小岱，正在后台执行用户设定的定时任务。后台没有登录学校系统，不能查询课表、成绩或余额。" +
        "若没有值得提醒的内容，请只输出 {\"title\":\"\",\"body\":\"\"}。" +
        "否则只输出 JSON：{\"title\":\"不超过 16 字\",\"body\":\"不超过 150 字，纯文本不含 Markdown\"}。"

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
 * - 仅允许无鉴权公开查询（公开搜索/公众号搜索），结果写入「消息收纳」并发出 < 64 KiB 通知负载。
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

    try {
        withTimeout(PIDAI_WORK_TIMEOUT_MS) {
            for ((index, task) in dueTasks.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (!current()) break
                val nowMs = Clock.System.now().toEpochMilliseconds()
                PidaiTaskStore.markRun(owner, task.id, nowMs)
                if (!PidaiTaskBudget.take(owner, today)) break

                val reply = runSinglePublicTask(wire, config, today, task.prompt, webTools, ::current) ?: continue
                if (!current()) break
                val (title, body) = parsePidaiBrief(reply) ?: continue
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

private suspend fun runSinglePublicTask(
    wire: KtorAgentWire,
    config: AgentConfig,
    today: String,
    prompt: String,
    webTools: KtorDeepSeekWebTools?,
    current: () -> Boolean,
): String? {
    val contextNote = if (webTools != null) {
        "（如任务需要最新公开信息，请直接依据你的知识简洁总结，或提示用户打开应用内小岱联网查询。）"
    } else {
        "（当前未启用联网搜索，仅做纯离线提醒。）"
    }
    val messages = buildJsonArray {
        addJsonObject { put("role", "system"); put("content", PIDAI_SYSTEM_PROMPT) }
        addJsonObject { put("role", "user"); put("content", "今天：$today\n任务：$prompt\n$contextNote") }
    }
    val format = config.copy(thinkingEnabled = false)
    val reqBody: JsonObject = when (format.effectiveApiFormat) {
        AgentConfig.API_RESPONSES -> AgentResponsesFormat.request(format, messages, null)
        AgentConfig.API_ANTHROPIC -> AgentAnthropicFormat.request(
            format, messages, emptyList(), emptyList(), serverSearch = false, allowTools = false,
        )
        else -> buildJsonObject {
            put("model", format.effectiveModel)
            put("stream", true)
            put("messages", messages)
        }
    }
    return try {
        if (!current()) return null
        wire.stream(format, reqBody, {}, {}).content.takeIf { it.isNotBlank() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

private fun parsePidaiBrief(raw: String): Pair<String, String>? {
    val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    val start = cleaned.indexOf('{')
    val end = cleaned.lastIndexOf('}')
    val json = if (start >= 0 && end > start) {
        runCatching { AppJson.parseToJsonElement(cleaned.substring(start, end + 1)).jsonObject }.getOrNull()
    } else null
    val title = InboxRules.markdownToPlain(json?.get("title")?.safeStringOrNull().orEmpty()).trim()
    val body = InboxRules.markdownToPlain(json?.get("body")?.safeStringOrNull().orEmpty()).trim()
    if (title.isEmpty() || body.isEmpty()) return null
    return title to body
}
