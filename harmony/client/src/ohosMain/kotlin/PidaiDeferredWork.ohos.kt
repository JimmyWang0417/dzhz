package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.agent.AgentFileSessions
import com.xjtu.toolbox.agent.AgentPushFocus
import com.xjtu.toolbox.agent.AgentTools
import com.xjtu.toolbox.agent.OwnIdentity
import com.xjtu.toolbox.agent.CompositeAgentTools
import com.xjtu.toolbox.agent.KtorAgentWire
import com.xjtu.toolbox.agent.KtorDeepSeekWebTools
import com.xjtu.toolbox.agent.KtorPidaiBackgroundRunner
import com.xjtu.toolbox.agent.KtorWechatSearch
import com.xjtu.toolbox.agent.PidaiBriefRules
import com.xjtu.toolbox.agent.PidaiDeferredPayload
import com.xjtu.toolbox.agent.PidaiTask
import com.xjtu.toolbox.agent.PidaiTaskBudget
import com.xjtu.toolbox.agent.PidaiTaskStore
import com.xjtu.toolbox.agent.ProactiveRules
import com.xjtu.toolbox.agent.SecureAgentConfig
import com.xjtu.toolbox.agent.StoredConversation
import com.xjtu.toolbox.agent.StoredMessage
import com.xjtu.toolbox.agent.WeeklyReportFacts
import com.xjtu.toolbox.agent.WeeklyReportPreferences
import com.xjtu.toolbox.agent.WeeklyReportText
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.data.l10n.DataStringsTable
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.SelfTodoRules
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.lms.LmsDueStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.platform.DeferredTask
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.weekdayZh
import com.xjtu.toolbox.widget.BalanceCardStore
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.number
import kotlinx.datetime.plus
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
    enabled = PidaiBriefRules.shouldSchedule(
        accountId = accountId,
        level = ProactiveRules.currentLevel(),
        hasTasks = tasks.isNotEmpty(),
    ),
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
 * 后台执行到点的小岱简报（早报 / 晚报 / 周报）与定时任务：
 * - 只读本机缓存、当前激活账号 ID 与 fail-closed 安全库中的模型配置，绝不加载密码或登录学校系统。
 * - 遵守 [ProactiveLevel]（OFF/LOW/STANDARD）、[WeeklyReportPreferences] 开关与每日预算 [PidaiTaskBudget.DAILY_BUDGET]。
 * - 简报与定时任务仅使用只读公开工具（公众号/联网搜索），结果写入「消息收纳」、追加至「推送记录」会话并输出 < 64 KiB 通知负载。
 */
internal suspend fun collectPidaiWork(id: Int): String = withContext(Dispatchers.IO) {
    if (id != PidaiDeferredPayload.WORK_ID) return@withContext ""
    val accounts = AccountStore()
    val owner = accounts.activeAccountId()?.takeIf { it.isNotBlank() && it != DEMO_ACCOUNT_ID } ?: return@withContext ""
    fun current() = accounts.activeAccountId() == owner

    val now = nowOnCampus()
    val today = now.date.toString()
    val level = ProactiveRules.currentLevel()
    val weeklyEnabled = WeeklyReportPreferences.isEnabled(owner)
    val dueBriefs = PidaiBriefRules.dueBriefs(now, level, weeklyEnabled)
    val dueTasks = PidaiTaskStore.due(now, PidaiTaskStore.all(owner))
    if (dueBriefs.isEmpty() && dueTasks.isEmpty()) return@withContext ""

    // Fail-closed: if the secure vault cannot be unlocked or read in background, skip LLM calls silently.
    // The Sunday weekly report still publishes its local-cache stats with the fallback comment.
    val config = attemptUnlessCancelled { SecureAgentConfig().load(owner) }.getOrNull()?.takeIf { it.isConfigured }
    if (!current()) return@withContext ""

    val receipt = currentCoroutineContext()[DeferredReceipt]
    val clickUri = XjtuDeepLink.linkFor(AppRoute.Agent) ?: "xjtu://agent"
    val strings = DataStrings.current
    val notices = mutableListOf<PidaiDeferredPayload.Notice>()
    var nextNoticeSlot = 0

    fun recordNotice(key: String, label: String, title: String, body: String, atMs: Long) {
        InboxStore.post(
            InboxItem(
                id = "pidai:$key:$today",
                category = InboxCategories.PIDAI,
                source = strings.pidaiBriefSource,
                title = title,
                body = body,
                time = atMs,
                route = AppRoute.Agent.id,
            ),
            owner,
        )
        appendPidaiPushLog(owner, title, body, label, now, atMs, ::current)
        if (notices.size < PidaiDeferredPayload.MAX_NOTICES) {
            notices += PidaiDeferredPayload.Notice(
                id = PidaiDeferredPayload.NOTICE_ID + (nextNoticeSlot % PidaiDeferredPayload.MAX_NOTICES),
                title = title,
                detail = body,
                clickUri = clickUri,
            )
            nextNoticeSlot++
        }
    }

    val wire = config?.let { KtorAgentWire(pidaiBackgroundClient, ::current, callbacks = Dispatchers.Default) }
    val wechat = config?.let { KtorWechatSearch(current = ::current) }
    val webTools = config?.webSearchKey?.takeIf { it.isNotBlank() && wechat != null }?.let { key ->
        KtorDeepSeekWebTools(apiKey = key, localFetch = wechat!!::readArticle, current = ::current, own = {
            val name = accounts.activeAccount()?.takeIf { it.accountId == owner }?.nickname
            OwnIdentity.of(owner, name.orEmpty())
        })
    }
    val tools = wechat?.let { CompositeAgentTools(it, listOfNotNull(webTools)) }

    try {
        withTimeout(PIDAI_WORK_TIMEOUT_MS) {
            for (kind in dueBriefs) {
                currentCoroutineContext().ensureActive()
                if (!current()) break
                if (kind != PidaiBriefRules.Kind.WEEKLY && (config == null || wire == null || tools == null)) continue
                if (PidaiBriefRules.hasRunToday(owner, kind, today)) continue
                val nowMs = Clock.System.now().toEpochMilliseconds()
                when (kind) {
                    PidaiBriefRules.Kind.MORNING -> {
                        val result = runPublicBrief(
                            kind = kind,
                            wire = wire, config = config, tools = tools, owner = owner, today = today,
                            prompt = "${PidaiBriefRules.MORNING_BRIEF_INSTRUCTION}\n\n${buildLocalSnapshot(owner, now, tomorrow = false)}",
                            current = ::current,
                        ) ?: continue
                        if (!current()) break
                        recordNotice(kind.key, strings.pidaiBriefLabelMorning, result.first, result.second, nowMs)
                    }
                    PidaiBriefRules.Kind.EVENING -> {
                        val result = runPublicBrief(
                            kind = kind,
                            wire = wire, config = config, tools = tools, owner = owner, today = today,
                            prompt = "${PidaiBriefRules.EVENING_BRIEF_INSTRUCTION}\n\n${buildLocalSnapshot(owner, now, tomorrow = true)}",
                            current = ::current,
                        ) ?: continue
                        if (!current()) break
                        recordNotice(kind.key, strings.pidaiBriefLabelEvening, result.first, result.second, nowMs)
                    }
                    PidaiBriefRules.Kind.WEEKLY -> {
                        val weekly = buildWeeklyReport(owner, now, nowMs, strings, wire, config, today, ::current)
                            ?: continue
                        if (!current()) break
                        if (!PidaiBriefRules.markOnce(owner, kind, today)) continue
                        recordNotice(kind.key, strings.pidaiBriefLabelWeekly, strings.pidaiBriefWeeklyTitle, weekly, nowMs)
                    }
                }
            }

            if (wire != null && config != null && tools != null) {
                for (task in dueTasks) {
                    currentCoroutineContext().ensureActive()
                    if (!current()) break
                    val nowMs = Clock.System.now().toEpochMilliseconds()
                    if (task !in PidaiTaskStore.all(owner)) continue
                    if (!PidaiTaskBudget.take(owner, today)) break
                    if (!current()) break

                    val (title, body) = KtorPidaiBackgroundRunner.runPublicTask(
                        wire = wire,
                        config = config,
                        today = today,
                        prompt = task.prompt,
                        tools = tools,
                        current = ::current,
                    ) ?: continue
                    currentCoroutineContext().ensureActive()
                    if (!current()) break
                    if (!PidaiTaskStore.markRunIfUnchanged(owner, task, nowMs)) continue
                    recordNotice("task:${task.id}", strings.pidaiBriefLabelTask, title, body, nowMs)
                }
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

private suspend fun runPublicBrief(
    kind: PidaiBriefRules.Kind,
    wire: KtorAgentWire?,
    config: AgentConfig?,
    tools: CompositeAgentTools?,
    owner: String,
    today: String,
    prompt: String,
    current: () -> Boolean,
): Pair<String, String>? {
    if (wire == null || config == null || tools == null) return null
    // Charge each attempt against the daily budget, but only mark a completed brief.
    currentCoroutineContext().ensureActive()
    if (!current() || !PidaiTaskBudget.take(owner, today)) return null
    if (!current()) return null
    val result = KtorPidaiBackgroundRunner.runPublicTask(
        wire = wire,
        config = config,
        today = today,
        prompt = prompt,
        tools = tools,
        current = current,
    ) ?: return null
    currentCoroutineContext().ensureActive()
    return result.takeIf { current() && PidaiBriefRules.markOnce(owner, kind, today) }
}

private suspend fun buildWeeklyReport(
    owner: String,
    now: LocalDateTime,
    nowMs: Long,
    strings: DataStringsTable,
    wire: KtorAgentWire?,
    config: AgentConfig?,
    today: String,
    current: () -> Boolean,
): String? {
    val dues = LmsDueStore.load(owner)
    val stats = WeeklyReportFacts.compute(
        dues = dues,
        transactions = emptyList(),
        today = now.date,
        nowMs = nowMs,
    )
    val content = WeeklyReportFacts.format(
        stats = stats,
        text = object : WeeklyReportText {
            override fun homeworkSummary(total: Int, completed: Int, overdue: Int): String =
                strings.reportHomeworkSummary(total, completed) +
                    if (overdue > 0) strings.reportHomeworkOverdue(overdue) else ""

            override fun nextWeekDdl(names: String, totalCount: Int): String =
                strings.reportNextWeekDdl(names) +
                    if (totalCount > WeeklyReportFacts.MAX_UPCOMING_NAMES) " " + strings.reportNextWeekMore(totalCount) else ""

            override fun cardSpent(thisWeek: String, prevWeek: String?, diffPercent: Int?): String {
                val compare = if (prevWeek != null && diffPercent != null) {
                    val direction = if (diffPercent >= 0) strings.reportCardMore else strings.reportCardLess
                    strings.reportCardCompare(prevWeek, direction, WeeklyReportFacts.absPercent(diffPercent))
                } else ""
                return strings.reportCardSpent(thisWeek, compare)
            }

            override val tipOverdue: String get() = strings.reportTipOverdue
            override val tipUpcoming: String get() = strings.reportTipUpcoming
            override val tipChill: String get() = strings.reportTipChill
        },
    ) ?: return null

    val data = content.lines.joinToString("\n")
    val comment = if (wire != null && config != null && PidaiTaskBudget.take(owner, today)) {
        // Adapt output schema to KtorPidaiBackgroundRunner's {"title","body"} contract with zero tool calls.
        val raw = KtorPidaiBackgroundRunner.runPublicTask(
            wire = wire,
            config = config,
            today = today,
            prompt = "${PidaiBriefRules.WEEKLY_COMMENT_INSTRUCTION}\n只输出 JSON：{\"title\":\"${strings.pidaiBriefWeeklyTitle}\",\"body\":\"不超过 40 字的一句点评\"}\n\n$data",
            tools = AgentTools.None,
            current = current,
            maxRounds = 1,
        )
        raw?.second?.trim()?.takeIf { it.isNotBlank() }
    } else null
    return "$data\n${strings.pidaiBriefSource}：${comment ?: content.fallbackComment}"
}

private fun buildLocalSnapshot(owner: String, now: LocalDateTime, tomorrow: Boolean): String {
    val targetDate = if (tomorrow) now.date.plus(1, DateTimeUnit.DAY) else now.date
    val agenda = attemptUnlessCancelled { launcherAgenda(owner).first }.getOrNull()
    val courses = agenda?.takeIf { it.start != null }?.coursesOn(targetDate).orEmpty()
    val summer = XjtuTime.isSummerTime(targetDate.month.number)
    val sorted = courses.map { it to it.clockMinutes(summer) }.sortedBy { it.second.first }
    return buildString {
        append("${if (tomorrow) "明天" else "今天"}：$targetDate\n课：")
        if (sorted.isEmpty()) {
            append("没有\n")
        } else {
            sorted.forEach { (course, clock) ->
                append("\n- ${minuteOfDayText(clock.first)}–${minuteOfDayText(clock.second)} ${course.courseName}｜${course.location}")
            }
        }
        val todos = attemptUnlessCancelled { SelfTodoStore.open(owner).take(8) }.getOrDefault(emptyList())
        if (todos.isNotEmpty()) {
            append("\n待办：")
            todos.forEach { t ->
                append("\n- ${t.title}${SelfTodoRules.dueText(t)?.let { "（截止 $it）" }.orEmpty()}")
            }
        }
        val balance = attemptUnlessCancelled { BalanceCardStore(owner).current(now.date).balance }.getOrNull()
        if (balance != null && balance >= 0f) {
            append("\n校园卡余额：${WeeklyReportFacts.moneyText(balance.toDouble())} 元")
        }
    }
}

@OptIn(ExperimentalUuidApi::class)
private fun appendPidaiPushLog(
    owner: String,
    title: String,
    body: String,
    label: String,
    now: LocalDateTime,
    atMs: Long,
    current: () -> Boolean,
) {
    if (!current()) return
    attemptUnlessCancelled {
        val hh = now.hour.toString().padStart(2, '0')
        val mm = now.minute.toString().padStart(2, '0')
        val header = "**$title**\n\n_${now.month.number}月${now.day}日 ${weekdayZh(now.dayOfWeek.ordinal + 1)} $hh:$mm · ${label}_"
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
