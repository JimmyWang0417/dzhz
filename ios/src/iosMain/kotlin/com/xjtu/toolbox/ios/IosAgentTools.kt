package com.xjtu.toolbox.ios

import com.xjtu.toolbox.agent.agentUserProfile
import com.xjtu.toolbox.profile.UsualCampus
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.profile.CallNames
import com.xjtu.toolbox.agent.AgentAppSettings
import com.xjtu.toolbox.agent.AgentCapability
import com.xjtu.toolbox.agent.AgentDocReader
import com.xjtu.toolbox.agent.AgentDocumentCache
import com.xjtu.toolbox.agent.AgentMemory
import com.xjtu.toolbox.agent.AgentToolBase
import com.xjtu.toolbox.agent.AgentToolDeck
import com.xjtu.toolbox.agent.AgentTools
import com.xjtu.toolbox.agent.LmsAgentQueries
import com.xjtu.toolbox.agent.LmsAttachmentHit
import com.xjtu.toolbox.agent.ToolApproval
import com.xjtu.toolbox.agent.ToolCallContext
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.USER_CONFIRMED_ARG
import com.xjtu.toolbox.agent.agentAddScheduleEvent
import com.xjtu.toolbox.agent.agentToolDefinitions
import com.xjtu.toolbox.agent.argBool
import com.xjtu.toolbox.agent.argInt
import com.xjtu.toolbox.agent.argStr
import com.xjtu.toolbox.agent.demoAgentQueries
import com.xjtu.toolbox.agent.emitImage
import com.xjtu.toolbox.agent.lmsRef
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.campus.IosAgentCampus
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.IosPublicHttp
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.isAvailableInDemo
import com.xjtu.toolbox.inbox.SelfTodoAgentTools
import com.xjtu.toolbox.ios.l10n.IosStrings
import com.xjtu.toolbox.lms.LmsDueStore
import com.xjtu.toolbox.lms.LmsUpload
import com.xjtu.toolbox.media.DownloadedFile
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.zyxf.ZyxfTransfer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

internal val IOS_AGENT_CAPABILITIES = setOf(
    AgentCapability.IMAGE_INPUT,
    AgentCapability.VOICE_INPUT,
    AgentCapability.APP_SETTINGS,
    AgentCapability.SCHEDULE_EVENT_WRITE,
    AgentCapability.FILE_SAVE,
    AgentCapability.SS_ACTIVITY,
    AgentCapability.OPEN_PAGE,
    AgentCapability.PAGE_CONTEXT,
)

/** 演示账号只看内置数据，不写本机日程、不下载、不改设置。 */
internal val IOS_DEMO_AGENT_CAPABILITIES =
    setOf(AgentCapability.IMAGE_INPUT, AgentCapability.VOICE_INPUT, AgentCapability.OPEN_PAGE)

/** 演示账号能用的查询，全部读内置的演示数据，不联网；另有偏好和打开页面。 */
private val DEMO_AGENT_TOOLS = setOf(
    "get_calendar", "get_schedule", "get_exam_schedule", "search_school_courses", "get_empty_rooms", "get_attendance",
    "get_grades", "get_card_info", "get_library", "get_textbooks", "get_lms", "get_lms_activity",
    "preference", "open_page", "calculate", "app_guide", "search_campus_guide",
)

/** 演示账号的工具：查询之外只有偏好和打开页面。 */
internal class IosDemoAgentTools(
    private val demo: DemoScheduleHost,
    memory: AgentMemory,
    interactive: Boolean,
) : AgentToolBase(memory, interactive, Dispatchers.IO) {
    private val queries = demoAgentQueries(demo)
    private val profile get() = demo.student.profileLines(CallNames.of(DEMO_ACCOUNT_ID, demo.student.name)).joinToString("\n")

    override val toolDefinitions: String by lazy {
        val all = AppJson.parseToJsonElement(iosToolDefinitions(IOS_DEMO_AGENT_CAPABILITIES)).jsonArray
        JsonArray(all.filter { AgentToolDeck.nameOf(it.jsonObject) in DEMO_AGENT_TOOLS }).toString()
    }

    override suspend fun run(name: String, args: JsonObject): String = when (name) {
        !in DEMO_AGENT_TOOLS -> ToolReply.notFound("tool", name)
        "open_page" -> openPage(args) { it.id in IOS_OPENABLE_ROUTE_IDS && it.isAvailableInDemo() }
        "preference" -> memory.handleTool(args)
        else -> answer(queries, name, args)
    }

    override suspend fun userContext(allowNetwork: Boolean): String = profile
}

private fun iosToolDefinitions(honored: Set<AgentCapability>, settings: AgentAppSettings? = null): String = agentToolDefinitions(
    honored,
    settings = settings,
    roomLocation = false,
    switchLibraryCampus = false,
)

/** 真实账号的工具层。每次取用新建一份，跟着当前这份会话走。 */
internal class IosAgentTools(
    private val workspace: IosWorkspace,
    private val session: IosCampusSession,
    private val campus: IosAgentCampus,
    memory: AgentMemory,
    private val settings: AgentAppSettings,
    interactive: Boolean,
) : AgentToolBase(memory, interactive, Dispatchers.IO) {
    private val schedule = IosAgentSchedule(workspace, session, campus)
    private val queries = iosAgentQueries(workspace, session, campus, schedule, memory)
    private val lmsQueries = LmsAgentQueries(campus.lms, workspace.cache, { LmsDueStore.load(session.accountId) })
    private val documents = AgentDocumentCache()

    override val appSettings: AgentAppSettings? get() = settings.takeIf { interactive }
    override val toolDefinitions: String by lazy { iosToolDefinitions(IOS_AGENT_CAPABILITIES, appSettings) }

    override val confirmsLocalWrites: Boolean get() = true
    override fun isCurrent(): Boolean = workspace.isCurrent()

    override suspend fun run(name: String, args: JsonObject): String = when {
        name == "open_page" -> openPage(args) { it.id in IOS_OPENABLE_ROUTE_IDS }
        name == "preference" -> memory.handleTool(args)
        name == "read_current_page" -> currentPage(args)
        name == "add_schedule_event" -> addEvent(args)
        name == "read_zyxf_file" -> readMaterial(args)
        name == "save_file" -> saveFile(args)
        name == "get_lms_activity" && !args.argStr("file").isNullOrBlank() -> readAttachment(args)
        name == "activity" && args.argStr("action") in setOf("apply", "cancel") ->
            campus.loginProblem(LoginType.SS)
                ?: campus.changeActivity(args.argStr("action")!!, args.argStr("id"), args.argBool(USER_CONFIRMED_ARG) == true) { show(it) }
        else -> answer(queries, name, args)
    }

    /** 首条系统提示里的用户画像：只用本机已有的资料，不为它联网。 */
    override suspend fun userContext(allowNetwork: Boolean): String {
        val id = session.accountId
        return agentUserProfile(
            callName = CallNames.forAgent(id, workspace.fullName),
            campus = UsualCampus.of(id).campus,
            accountType = session.accountType,
            studentId = id,
            term = ScheduleCache.readCurrentTerm(workspace.cache),
            profile = session.cachedProfile(),
            college = null,
            thisYear = todayOnCampus().year,
        )
    }

    private suspend fun addEvent(args: JsonObject): String = agentAddScheduleEvent(
        args, session.accountId, workspace.cache, workspace.schedule.customCourses, { schedule.load(null) }, ::isCurrent,
    ).also { if (it.startsWith("ok:")) IosSignals.scheduleChanged() }

    // ── 文件 ──

    private fun options(args: JsonObject) = AgentDocReader.Options(
        args.argStr("pages"), args.argStr("mode") ?: "auto", args.argInt("text_offset") ?: 0, args.argStr("query"),
    )

    private suspend fun read(document: AgentDocumentCache.Document, args: JsonObject): String {
        val doc = AgentDocReader.read(IosAgentDocs, document.name, document.bytes, options(args), ocr = null)
        images.emitImage(doc.images)
        return doc.text
    }

    private suspend fun readMaterial(args: JsonObject): String {
        val id = args.argInt("file_id")?.takeIf { it > 0 } ?: return ToolReply.missing("file_id")
        return read(checkNotNull(documents.getOrLoad("zyxf:$id") { downloadMaterial(id) }), args)
    }

    private suspend fun downloadMaterial(id: Int): AgentDocumentCache.Document {
        val chunks = mutableListOf<ByteArray>()
        var total = 0L
        val meta = ZyxfTransfer(IosPublicHttp.client).download(id) { chunk ->
            total += chunk.size
            require(total <= MAX_FILE_BYTES) { IosStrings.current.agentFileExceedsZyxfLimit }
            chunks += chunk.copyOf()
        }
        val bytes = ByteArray(total.toInt())
        var offset = 0
        chunks.forEach {
            it.copyInto(bytes, offset)
            offset += it.size
        }
        return AgentDocumentCache.Document(meta.name, bytes)
    }

    private suspend fun findAttachment(args: JsonObject): LmsAttachmentHit =
        campus.loginProblem(LoginType.LMS)?.let { LmsAttachmentHit(reply = it) }
            ?: lmsQueries.findAttachment(args.lmsRef(), args.argStr("file"))

    private suspend fun download(upload: LmsUpload): AgentDocumentCache.Document =
        checkNotNull(documents.getOrLoad("lms:${upload.id}:${upload.name}") {
            require(upload.size <= MAX_FILE_BYTES) { IosStrings.current.agentFileExceedsLmsLimit }
            campus.lms.uploadBytes(upload)?.let { AgentDocumentCache.Document(upload.name, it) }
        }) { IosStrings.current.agentAttachmentNoUrl }

    private suspend fun readAttachment(args: JsonObject): String {
        val found = findAttachment(args)
        val upload = found.upload ?: return found.reply
        return read(download(upload), args)
    }

    private suspend fun saveFile(args: JsonObject): String {
        val saved = when (args.argStr("source")) {
            "zyxf" -> saveIosMaterial(workspace, args.argInt("file_id")?.takeIf { it > 0 } ?: return ToolReply.missing("file_id"))
            "lms" -> {
                val found = findAttachment(args)
                val upload = found.upload ?: return found.reply
                val document = download(upload)
                IosFiles(workspace).save(document.name, upload.type.ifBlank { "application/octet-stream" }, document.bytes, DownloadedFile.CATEGORY_LMS)
            }
            else -> return ToolReply.badValue("source", "zyxf/lms")
        }
        return "ok: saved; file: ${saved.name}; where: 我的 → 下载管理" // l10n-ignore
    }

    private companion object {
        const val MAX_FILE_BYTES = 24L * 1024 * 1024
    }
}

/** 学辅资料下载到「下载管理」，边下边写。 */
internal suspend fun saveIosMaterial(workspace: IosWorkspace, fileId: Int): DownloadedFile {
    val files = IosFiles(workspace)
    val stored = files.receive(IosFiles.folderOf(DownloadedFile.CATEGORY_ZYXF)) { write ->
        ZyxfTransfer(IosPublicHttp.client).download(fileId, write).let { IosReceived(it.name, it.mime, it.size) }
    }
    return files.register(stored, DownloadedFile.CATEGORY_ZYXF, zyxfFileId = fileId)
}

/** 待办会留在本机，添加、标完成之前先让用户点头；计划卡片上的「加入」是用户自己点的，直接执行。 */
internal object IosTodoAgentTools : AgentTools by SelfTodoAgentTools {
    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrNull() ?: return null
        val action = if (toolName == "todo") args.argStr("action") else toolName
        val title = args.argStr("title")?.trim().orEmpty()
        if (title.isEmpty()) return null
        return when (action) {
            "add", "add_todo" -> ToolApproval(
                IosStrings.current.agentApproveAddTodoTitle,
                title + args.argStr("due")?.trim()?.takeIf { it.isNotEmpty() }?.let { IosStrings.current.agentApproveDueSuffix(it) }.orEmpty(),
                ToolApproval.Kind.LOCAL,
            )
            "done", "complete_todo" -> ToolApproval(IosStrings.current.agentApproveCompleteTodoTitle, title, ToolApproval.Kind.LOCAL)
            else -> null
        }
    }
}
