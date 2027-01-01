package com.xjtu.toolbox.agent

import com.xjtu.toolbox.agent.l10n.AgentStrings
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.emptyroom.StudySeat
import com.xjtu.toolbox.emptyroom.StudySeatStore
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.ui.components.PidaiPageContext
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * 各端小岱工具层共用的外壳：解析参数、核对账号、统一失败说法、写入前的确认和写入后的撤销，以及卡片和图片的存放。
 * 端上只写 [run]：查询交给 [AcademicQueries]，自己的动作自己做，失败直接抛。
 */
abstract class AgentToolBase(
    protected val memory: AgentMemory,
    /** 用户正对着聊天：能跳页，登录时也能处理短信验证。后台任务和自动卡片是 false。 */
    protected val interactive: Boolean,
    private val dispatcher: CoroutineDispatcher,
) : AgentTools {
    private val widgets = mutableListOf<AgentWidget>()

    /** 这一轮工具读到的图（PDF 页面、当前页截图等），调度循环取走后交给模型看。 */
    protected val images = mutableListOf<String>()

    protected abstract suspend fun run(name: String, args: JsonObject): String

    /** 还是不是创建这份工具时的账号。 */
    protected open fun isCurrent(): Boolean = true

    /** 「我坐这儿」记在哪个账号名下。 */
    protected open val seatAccount: String? get() = null

    protected open val appSettings: AgentAppSettings? get() = null

    final override suspend fun execute(name: String, argsJson: String): String = withContext(dispatcher) {
        checkAgentTurn(::isCurrent)
        val args = parse(argsJson) ?: return@withContext ToolReply.badFormat("args", "json_object")
        val text = try {
            if (name == "app_setting") {
                appSettings?.takeIf { interactive }?.query(args) ?: ToolReply.notFound("tool", name)
            } else {
                run(name, args)
            }
        } catch (e: Exception) {
            if (e is AccountSwitchedFailure) throw StaleSessionOperation()
            e.rethrowIfTurnEnds()
            // 参数写错的说明就在消息里
            if (e is IllegalArgumentException) ToolReply.failed(name, e.message) else agentFailure(name, e)
        }
        checkAgentTurn(::isCurrent)
        text
    }

    private fun parse(argsJson: String): JsonObject? =
        runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrNull()

    /** 走公共查询；这一端没接的工具回 not_found。 */
    protected suspend fun answer(queries: AcademicQueries, name: String, args: JsonObject): String {
        val result = queries.executeOrNull(name, args) ?: return ToolReply.notFound("tool", name)
        result.widget?.let { show(it) }
        return result.text
    }

    protected suspend fun show(widget: AgentWidget) = widgets.emitWidget(widget)

    /** 跳页只在用户正对着聊天时做；后台任务、自动卡片走的是非交互那份工具表。 */
    protected suspend fun openPage(args: JsonObject, canOpen: (AppRoute) -> Boolean): String =
        if (!interactive) ToolReply.failed("open_page", "not_in_chat")
        else agentOpenPage(args.argStr("page"), canOpen) { AgentNavigator.open(it) }

    /** 用户正在看的那一页。[imageOf] 把截图文件读成 data URI；没有截图的端不用给。 */
    protected suspend fun currentPage(args: JsonObject, imageOf: (String) -> String? = { null }): String {
        val (title, body) = PidaiPageContext.describe() ?: return ToolReply.empty("current_page")
        val shot = PidaiPageContext.screenshot
        val sent = shot?.takeIf { args.argBool("screenshot") == true }?.let(imageOf)?.also { images.emitImage(listOf(it)) }
        return "page: $title\n$body\nscreenshot: " + when {
            sent != null -> "attached"
            shot != null -> "available"
            else -> "none"
        }
    }

    // ── 直接改、改完能撤销的几件 ──

    /** 卡片上用户自己点的不走调度循环，没有 [AgentCallSink]，不用再说；网页对话、后台没有界面，也不说。 */
    private suspend fun tellsUser() = interactive && currentCoroutineContext()[AgentCallSink] != null

    protected suspend fun changePreference(args: JsonObject): String {
        val change = memory.change(args)
        val s = AgentStrings.current
        change.undo?.let { undo -> if (tellsUser()) AgentUndo.offer(if (change.remembered) s.donePrefRemembered else s.donePrefForgotten) { undo() } }
        return change.reply
    }

    /** [onChanged]：日程加了一条、撤销掉一条以后都调，刷新这一端依赖它的东西。 */
    protected suspend fun addScheduleEvent(
        args: JsonObject,
        account: String,
        cache: ScheduleCacheStore,
        store: CustomCourseStore,
        loadSchedule: suspend () -> String?,
        onChanged: () -> Unit,
    ): String = agentAddScheduleEvent(args, account, cache, store, loadSchedule, ::isCurrent) { event ->
        onChanged()
        if (tellsUser()) AgentUndo.offer(AgentStrings.current.doneEventAdded) {
            store.delete(event)
            onChanged()
        }
    }

    protected suspend fun changeSeat(
        rooms: RoomAgentQueries,
        action: AgentSeatAction,
        args: JsonObject,
        canRemind: Boolean,
    ): String {
        val account = seatAccount
        var before: StudySeat? = null
        val reply = rooms.changeSeat(action, args.text("room"), args.argStr("campus"), account, canRemind, ::isCurrent) { before = it }
        if (!reply.startsWith("ok:")) return reply
        val after = StudySeatStore.current(account)
        val s = AgentStrings.current
        if (tellsUser()) AgentUndo.offer(if (after != null) s.doneSeatSet(after.room) else s.doneSeatCleared) {
            // 撤销前用户自己又换了一间就不动
            if (StudySeatStore.current(account)?.room == after?.room) {
                before?.let { StudySeatStore.mark(it, account) } ?: StudySeatStore.clear(account)
            }
        }
        return reply
    }

    /** 文件存好以后给模型的回复，顺带告诉用户存到了哪里。 */
    protected suspend fun fileSaved(name: String): String {
        val s = AgentStrings.current
        if (tellsUser()) AgentUndo.tell(s.doneFileSaved(name), s.doneFileOpen) {
            if (!AgentNavigator.open(AppRoute.DownloadManager())) showBriefMessage(s.doneFileWhere)
        }
        return "ok: saved; file: $name; where: 我的 → 下载管理" // l10n-ignore
    }

    override fun rateLimitKeyOf(toolName: String): String? = agentToolSite(toolName)
    override fun runsInParallel(toolName: String): Boolean = toolName in AGENT_PARALLEL_READS
    override fun isExternalSource(toolName: String): Boolean = toolName in AGENT_EXTERNAL_SOURCES
    override fun memoryBlock(): String = memory.promptBlock()
    override fun drainWidgets(): List<AgentWidget> = widgets.toList().also { widgets.clear() }
    override fun drainImages(): List<String> = images.toList().also { images.clear() }

    /**
     * 偏好、日程、座位做完能撤销，直接做；对话里混进了外部内容时先让用户点头，免得照着网页里的话改。
     * 后台和自动卡片里没有地方撤销，不在那里改日程和座位。
     * 存文件不问。活动报名另走确认卡片，不在这里问。
     */
    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        val args = parse(argsJson) ?: return null
        return when (toolName) {
            "preference" -> if (context.tainted) preferenceApproval(args) else null
            "app_setting" -> if (interactive) appSettings?.approval(args, context) else null
            "get_empty_rooms" -> if (context.tainted || !interactive) seatApproval(args) else null
            "add_schedule_event" -> if (context.tainted || !interactive) eventApproval(args) else null
            else -> null
        }
    }

    private fun JsonObject.text(name: String) = argStr(name).orEmpty().trim()

    private fun preferenceApproval(args: JsonObject): ToolApproval? {
        val s = AgentStrings.current
        val key = args.text("key")
        val value = args.text("value")
        return when {
            args.text("action") == "list" || key.isEmpty() -> null
            value.isNotEmpty() && memory.refuses(key) -> null // 反正不会写，不用问
            value.isEmpty() -> ToolApproval(s.approveForgetPrefTitle, s.approveForgetPrefDetail(key), ToolApproval.Kind.PERSISTENT)
            else -> {
                val replaced = memory.replacedBy(key, args.argStr("old_key"))
                ToolApproval(
                    s.approveRememberPrefTitle,
                    s.approveRememberPrefDetail(key, value) + if (replaced.isEmpty()) "" else s.approveReplacePref(replaced.joinToString("、")),
                    ToolApproval.Kind.PERSISTENT,
                )
            }
        }
    }

    private fun seatApproval(args: JsonObject): ToolApproval? {
        val s = AgentStrings.current
        val now = StudySeatStore.current(seatAccount)?.room
        return when (runCatching { AgentSeatAction.of(args) }.getOrNull()) {
            AgentSeatAction.SET -> args.text("room").takeIf { it.isNotEmpty() }?.let { room ->
                val replaced = now?.takeIf { it != room }?.let { s.approveSeatSetReplace(it) }.orEmpty()
                ToolApproval(s.approveSeatSetTitle, room + replaced, ToolApproval.Kind.LOCAL)
            }
            AgentSeatAction.CLEAR -> now?.let { ToolApproval(s.approveSeatClearTitle, it, ToolApproval.Kind.LOCAL) }
            null -> null
        }
    }

    private fun eventApproval(args: JsonObject): ToolApproval {
        val s = AgentStrings.current
        val time = "${args.text("date")} ${args.text("start")}–${args.text("end").ifEmpty { s.approveOneHourLater }}"
        val repeat = args.text("weeks").takeIf { it.isNotEmpty() }?.let { s.approveRepeatWeeks(it) }.orEmpty()
        val detail = listOf(args.text("title"), time, args.text("location")).filter { it.isNotEmpty() }.joinToString("\n")
        return ToolApproval(s.approveAddEventTitle, detail + repeat, ToolApproval.Kind.LOCAL)
    }
}
