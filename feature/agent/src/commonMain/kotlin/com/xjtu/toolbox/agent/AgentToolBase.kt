package com.xjtu.toolbox.agent

import com.xjtu.toolbox.agent.l10n.AgentStrings
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.emptyroom.StudySeatStore
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.PidaiPageContext
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * 各端小岱工具层共用的外壳：解析参数、核对账号、统一失败说法、写入前的确认，以及卡片和图片的存放。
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

    /** 加日程、存文件执行前要不要也问一句。 */
    protected open val confirmsLocalWrites: Boolean get() = false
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

    override fun rateLimitKeyOf(toolName: String): String? = agentToolSite(toolName)
    override fun runsInParallel(toolName: String): Boolean = toolName in AGENT_PARALLEL_READS
    override fun isExternalSource(toolName: String): Boolean = toolName in AGENT_EXTERNAL_SOURCES
    override fun memoryBlock(): String = memory.promptBlock()
    override fun drainWidgets(): List<AgentWidget> = widgets.toList().also { widgets.clear() }
    override fun drainImages(): List<String> = images.toList().also { images.clear() }

    /** 会留在本机的改动先让用户点头。活动报名另走确认卡片，不在这里问。 */
    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        val args = parse(argsJson) ?: return null
        return when (toolName) {
            "preference" -> preferenceApproval(args)
            "app_setting" -> if (interactive) appSettings?.approval(args, context) else null
            "get_empty_rooms" -> seatApproval(args)
            "add_schedule_event" -> if (confirmsLocalWrites) eventApproval(args) else null
            "save_file" -> if (confirmsLocalWrites) fileApproval(args) else null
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
            value.isEmpty() -> ToolApproval(s.approveForgetPrefTitle, s.approveForgetPrefDetail(key), ToolApproval.Kind.PERSISTENT)
            else -> ToolApproval(s.approveRememberPrefTitle, s.approveRememberPrefDetail(key, value), ToolApproval.Kind.PERSISTENT)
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

    private fun fileApproval(args: JsonObject): ToolApproval {
        val s = AgentStrings.current
        val file = if (args.text("source") == "lms") s.approveSaveLmsFile(args.text("file")) else s.approveSaveZyxfFile(args.text("file_id"))
        return ToolApproval(s.approveSaveFileTitle, file, ToolApproval.Kind.LOCAL)
    }
}
