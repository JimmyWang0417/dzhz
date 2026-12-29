package com.xjtu.toolbox.ios

import com.xjtu.toolbox.account.ProvinceCode
import com.xjtu.toolbox.agent.AcademicQueries
import com.xjtu.toolbox.agent.AgentAppSettings
import com.xjtu.toolbox.agent.AgentCapability
import com.xjtu.toolbox.agent.AgentMemory
import com.xjtu.toolbox.agent.AgentNavigator
import com.xjtu.toolbox.agent.AgentScheduleEventPlan
import com.xjtu.toolbox.agent.AgentToolDeck
import com.xjtu.toolbox.agent.AgentTools
import com.xjtu.toolbox.agent.AgentWidget
import com.xjtu.toolbox.agent.LmsActivityHit
import com.xjtu.toolbox.agent.LmsAgentQueries
import com.xjtu.toolbox.agent.LmsCourseHit
import com.xjtu.toolbox.agent.ToolApproval
import com.xjtu.toolbox.agent.ToolCallContext
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.USER_CONFIRMED_ARG
import com.xjtu.toolbox.agent.agentOpenPage
import com.xjtu.toolbox.agent.agentScheduleEventPlan
import com.xjtu.toolbox.agent.agentToolDefinitions
import com.xjtu.toolbox.agent.agentToolSite
import com.xjtu.toolbox.agent.argBool
import com.xjtu.toolbox.agent.argInt
import com.xjtu.toolbox.agent.argStr
import com.xjtu.toolbox.agent.emitImage
import com.xjtu.toolbox.agent.emitWidget
import com.xjtu.toolbox.agent.lmsRef
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.campus.IosAgentCampus
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.IosPublicHttp
import com.xjtu.toolbox.demo.isAvailableInDemo
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.inbox.SelfTodoAgentTools
import com.xjtu.toolbox.lms.LmsActivityType
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsUpload
import com.xjtu.toolbox.media.DownloadedFile
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.CustomCourseConflicts
import com.xjtu.toolbox.schedule.MAX_SECTIONS
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.ui.components.PidaiPageContext
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.zyxf.ZyxfTransfer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.time.Clock
import com.xjtu.toolbox.ios.l10n.IosStrings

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

private val PARALLEL_READS = setOf(
    "get_calendar", "get_schedule", "get_exam_schedule", "search_school_courses", "get_empty_rooms", "get_attendance",
    "get_grades", "get_card_info", "get_notifications", "search_yellow_page", "find_faculty", "get_library", "list_zyxf",
    "read_zyxf_file", "get_textbooks", "get_coupons", "get_lms", "get_lms_activity", "get_fitness_score", "calculate",
    "app_guide", "search_campus_guide", "read_current_page",
)
private val EXTERNAL_SOURCES = setOf(
    "get_notifications", "list_zyxf", "read_zyxf_file", "get_lms", "get_lms_activity", "activity", "read_current_page", "find_faculty",
)

/** 演示账号的工具：查询之外只有偏好和打开页面。 */
internal class IosDemoAgentTools(
    private val queries: AcademicQueries,
    memory: AgentMemory,
    private val profile: String,
    interactive: Boolean,
) : IosAgentToolBase(memory, interactive) {
    override val toolDefinitions: String by lazy {
        val all = AppJson.parseToJsonElement(definitions(IOS_DEMO_AGENT_CAPABILITIES)).jsonArray
        JsonArray(all.filter { AgentToolDeck.nameOf(it.jsonObject) in DEMO_AGENT_TOOLS }).toString()
    }

    override suspend fun run(name: String, args: JsonObject): String = when (name) {
        !in DEMO_AGENT_TOOLS -> ToolReply.notFound("tool", name)
        "open_page" -> openPage(args) { it.isAvailableInDemo() }
        "preference" -> memory.handleTool(args)
        else -> query(queries, name, args)
    }

    override suspend fun userContext(allowNetwork: Boolean): String = profile
}

/** 两种账号共用的部分：工具表、确认、异常口径和卡片的存放。 */
internal abstract class IosAgentToolBase(protected val memory: AgentMemory, private val interactive: Boolean) : AgentTools {
    private val widgets = mutableListOf<AgentWidget>()
    protected val images = mutableListOf<String>()

    /** 执行一件工具；抛出的普通异常由 [execute] 换成给模型看的原因。 */
    protected abstract suspend fun run(name: String, args: JsonObject): String

    protected open fun ensureCurrent() = Unit

    protected fun definitions(honored: Set<AgentCapability>): String = agentToolDefinitions(
        honored,
        settingKeys = AgentAppSettings.keys,
        roomLocation = false,
        switchLibraryCampus = false,
    )

    final override suspend fun execute(name: String, argsJson: String): String = withContext(Dispatchers.IO) {
        ensureCurrent()
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrNull()
            ?: return@withContext ToolReply.badFormat("args", "json_object")
        val text = try {
            run(name, args)
        } catch (e: Exception) {
            when (e) {
                // 登录过期由调度循环收尾，不让模型自己反复重试
                is CancellationException, is SessionExpiredFailure -> throw e
                is AccountSwitchedFailure -> throw StaleSessionOperation()
                // 参数写错的说明就在消息里
                is IllegalArgumentException -> ToolReply.failed(name, e.message)
                else -> ToolReply.failed(name, FriendlyError.of(e, "查询")) // l10n-ignore
            }
        }
        ensureCurrent()
        text
    }

    protected suspend fun query(queries: AcademicQueries, name: String, args: JsonObject): String {
        val result = queries.executeOrNull(name, args) ?: return ToolReply.notFound("tool", name)
        result.widget?.let { widgets.emitWidget(it) }
        return result.text
    }

    /** 跳页只在用户正对着聊天时做。 */
    protected suspend fun openPage(args: JsonObject, allowed: (AppRoute) -> Boolean): String {
        if (!interactive) return ToolReply.failed("open_page", "not_in_chat")
        return agentOpenPage(
            args.argStr("page"),
            canOpen = { it.id in IOS_OPENABLE_ROUTE_IDS && allowed(it) },
        ) { AgentNavigator.open(it) }
    }

    override fun rateLimitKeyOf(toolName: String): String? = agentToolSite(toolName)
    override fun runsInParallel(toolName: String): Boolean = toolName in PARALLEL_READS
    override fun isExternalSource(toolName: String): Boolean = toolName in EXTERNAL_SOURCES
    override fun memoryBlock(): String = memory.promptBlock()
    override fun drainWidgets(): List<AgentWidget> = widgets.toList().also { widgets.clear() }
    override fun drainImages(): List<String> = images.toList().also { images.clear() }

    /** 会留在本机的改动都先让用户点头。活动报名另走确认卡片，不在这里问。 */
    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrNull() ?: return null
        fun arg(name: String) = args.argStr(name).orEmpty().trim()
        return when (toolName) {
            "preference" -> when {
                arg("action") == "list" || arg("key").isEmpty() -> null
                arg("value").isEmpty() ->
                    ToolApproval(IosStrings.current.agentApproveForgetPrefTitle, IosStrings.current.agentApproveForgetPrefBody(arg("key")), ToolApproval.Kind.PERSISTENT)
                else -> ToolApproval(
                    IosStrings.current.agentApproveRememberPrefTitle, IosStrings.current.agentApproveRememberPrefBody(arg("key"), arg("value")), ToolApproval.Kind.PERSISTENT,
                )
            }
            "app_setting" -> AgentAppSettings.approval(args)
            "add_schedule_event" -> ToolApproval(
                IosStrings.current.agentApproveAddEventTitle,
                listOf(arg("title"), "${arg("date")} ${arg("start")}–${arg("end").ifEmpty { IosStrings.current.agentApproveOneHourLater }}", arg("location"))
                    .filter { it.isNotEmpty() }.joinToString("\n") +
                    arg("weeks").takeIf { it.isNotEmpty() }?.let { IosStrings.current.agentApproveRepeatWeeks(it) }.orEmpty(),
                ToolApproval.Kind.LOCAL,
            )
            "save_file" -> ToolApproval(
                IosStrings.current.agentApproveSaveFileTitle,
                if (arg("source") == "lms") IosStrings.current.agentApproveSaveLmsFile(arg("file")) else IosStrings.current.agentApproveSaveZyxfFile(arg("file_id")),
                ToolApproval.Kind.LOCAL,
            )
            else -> null
        }
    }
}

/** 真实账号的工具层。每次取用新建一份，跟着当前这份会话走。 */
internal class IosAgentTools(
    private val workspace: IosWorkspace,
    private val session: IosCampusSession,
    private val campus: IosAgentCampus,
    memory: AgentMemory,
    settings: AgentAppSettings,
    interactive: Boolean,
) : IosAgentToolBase(memory, interactive) {
    private val schedule = IosAgentSchedule(workspace, session, campus)
    private val queries = iosAgentQueries(workspace, session, campus, schedule, memory, settings)
    private val lmsQueries = LmsAgentQueries(campus.lms, workspace.cache, { LmsDeadlineCache.load(session.accountId) })
    private val documents = DocumentCache()

    override val toolDefinitions: String by lazy { definitions(IOS_AGENT_CAPABILITIES) }

    override fun ensureCurrent() {
        if (!workspace.isCurrent()) throw StaleSessionOperation()
    }

    override suspend fun run(name: String, args: JsonObject): String = when {
        name == "open_page" -> openPage(args) { true }
        name == "preference" -> memory.handleTool(args)
        name == "read_current_page" -> currentPage(args)
        name == "add_schedule_event" -> addEvent(args)
        name == "read_zyxf_file" -> readMaterial(args)
        name == "save_file" -> saveFile(args)
        name == "get_lms_activity" && !args.argStr("file").isNullOrBlank() -> readAttachment(args)
        name == "activity" && args.argStr("action") in setOf("apply", "cancel") ->
            campus.loginProblem(LoginType.SS)
                ?: campus.changeActivity(args.argStr("action")!!, args.argStr("id"), args.argBool(USER_CONFIRMED_ARG) == true)
        else -> query(queries, name, args)
    }

    /** 首条系统提示里的用户画像：只用本机已有的资料，不为它联网。 */
    override suspend fun userContext(allowNetwork: Boolean): String {
        val profile = session.cachedProfile()
        val id = session.accountId
        val enrolled = ProvinceCode.enrollYear(id, todayOnCampus().year)
        return listOfNotNull(
            (profile?.name?.ifBlank { null } ?: workspace.nickname)?.let { "- 姓名：$it" }, // l10n-ignore
            // 登录名可能是手机号，那就不当学号写
            id.takeUnless { it.length == 11 && it.startsWith("1") }
                ?.let { "- 学号：$it" + enrolled?.let { year -> "（$year 级，$year 年秋入学）" }.orEmpty() }, // l10n-ignore
            "- 身份：" + if (session.accountType == AccountType.POSTGRADUATE) "研究生" else "本科生", // l10n-ignore
            ScheduleCache.readCurrentTerm(workspace.cache)?.let { "- 当前学期：$it" }, // l10n-ignore
            profile?.departmentName?.ifBlank { null }?.let { "- 学院：$it" }, // l10n-ignore
            profile?.academyName?.ifBlank { null }?.let { "- 书院：$it" }, // l10n-ignore
            profile?.professionName?.ifBlank { null }?.let { "- 专业：$it" }, // l10n-ignore
            profile?.className?.ifBlank { null }?.let { "- 班级：$it" }, // l10n-ignore
            profile?.campusName?.ifBlank { null }?.let { "- 校区：$it" }, // l10n-ignore
        ).joinToString("\n")
    }

    private suspend fun currentPage(args: JsonObject): String {
        val (title, body) = PidaiPageContext.describe() ?: return ToolReply.empty("current_page")
        // iOS 没有存叫出小岱那一刻的截图，如实说没有
        val note = if (args.argBool("screenshot") == true) "none（iOS 暂不支持页面截图）" else "none" // l10n-ignore
        return "page: $title\n$body\nscreenshot: $note"
    }

    // ── 日程 ──

    /** 只加进当前学期。和课程或已有日程撞上时默认不写，把冲突交给模型去问用户。 */
    private suspend fun addEvent(args: JsonObject): String {
        val title = args.argStr("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return ToolReply.missing("title")
        val day = args.argStr("date")?.trim()?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: return ToolReply.badFormat("date", "yyyy-MM-dd")
        val start = clock(args.argStr("start")) ?: return ToolReply.badFormat("start", "HH:mm")
        val endText = args.argStr("end")?.trim().orEmpty()
        val end = if (endText.isEmpty()) start + 60 else clock(endText) ?: return ToolReply.badFormat("end", "HH:mm")
        if (end !in start + 1..LAST_MINUTE) return ToolReply.outOfRange("end", "> start，且不跨天") // l10n-ignore

        val cache = workspace.cache
        if (!ScheduleCache.isReady(cache, null)) schedule.load(null)?.let { return it }
        val term = ScheduleCache.readCurrentTerm(cache) ?: return ToolReply.failed("add_schedule_event", "no_term_code")
        val termStart = ScheduleCache.readStartDate(cache, term) ?: return ToolReply.failed("add_schedule_event", "no_term_start_date")
        val plan = agentScheduleEventPlan(
            accountId = session.accountId, termCode = term, termStart = termStart, day = day,
            title = title, startMinute = start, endMinute = end,
            location = args.argStr("location"), note = args.argStr("note"), weeks = args.argStr("weeks"),
            summerNow = XjtuTime.isSummerTime(todayOnCampus().month.ordinal + 1),
            createdAt = Clock.System.now().toEpochMilliseconds(),
        )
        val ready = when (plan) {
            is AgentScheduleEventPlan.Invalid -> return plan.reply
            is AgentScheduleEventPlan.Ready -> plan
        }
        val conflicts = conflictsWith(ready)
        if (conflicts.isNotEmpty() && args.argBool("force") != true) {
            return "error: conflict; not_added: true; with: ${conflicts.joinToString("；")}; retry_with: force=true"
        }
        ensureCurrent()
        workspace.schedule.customCourses.insert(ready.event)
        IosSignals.scheduleChanged()
        return "ok: added; term: $term; title: $title; weekday: ${ready.event.dayOfWeek}; " +
            "time: ${minuteOfDayText(start)}-${minuteOfDayText(end)}; " +
            "weeks: ${CustomCourseConflicts.describeWeeks(ready.weeks.sorted())}" +
            if (conflicts.isEmpty()) "" else "; overlaps_kept: ${conflicts.joinToString("；")}"
    }

    private suspend fun conflictsWith(plan: AgentScheduleEventPlan.Ready): List<String> {
        val event = plan.event
        fun shared(weekBits: String) = CustomCourseConflicts.sharedWeeks(event.weekBits, weekBits)
        val own = workspace.schedule.customCourses
            .getConflicts(session.accountId, event.termCode, event.dayOfWeek, 1, MAX_SECTIONS)
            .filter { CustomCourseConflicts.conflicts(event.toCourseItem(), it.toCourseItem(), sameTerm = true) }
            .map { "${it.courseName}（自建，${CustomCourseConflicts.describeWeeks(shared(it.weekBits))}）" } // l10n-ignore
        val official = ScheduleCache.readCourses(workspace.cache, event.termCode).orEmpty()
            .filter { plan.overlapsOfficialTime(it) && shared(it.weekBits).isNotEmpty() }
            .map { "${it.courseName}（课程，${CustomCourseConflicts.describeWeeks(shared(it.weekBits))}）" } // l10n-ignore
        return own + official
    }

    private fun clock(text: String?): Int? {
        val (hour, minute) = CLOCK.matchEntire(text?.trim().orEmpty())?.destructured ?: return null
        return (hour.toInt() * 60 + minute.toInt()).takeIf { hour.toInt() < 24 && minute.toInt() < 60 }
    }

    // ── 文件 ──

    private fun options(args: JsonObject) = IosDocOptions(
        args.argStr("pages"), args.argStr("mode") ?: "auto", args.argInt("text_offset") ?: 0, args.argStr("query"),
    )

    private suspend fun read(name: String, bytes: ByteArray, args: JsonObject): String {
        val document = IosAgentDocs.read(name, bytes, options(args))
        images.emitImage(document.images)
        return document.text
    }

    private suspend fun readMaterial(args: JsonObject): String {
        val id = args.argInt("file_id")?.takeIf { it > 0 } ?: return ToolReply.missing("file_id")
        val (name, bytes) = documents.get("zyxf:$id") { downloadMaterial(id) }
        return read(name, bytes, args)
    }

    private suspend fun downloadMaterial(id: Int): Pair<String, ByteArray> {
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
        return meta.name to bytes
    }

    private class Attachment(val upload: LmsUpload? = null, val reply: String = "")

    /** 老师发的和本人交的都算；名字对上多个时把候选还给模型。 */
    private suspend fun findAttachment(args: JsonObject): Attachment {
        campus.loginProblem(LoginType.LMS)?.let { return Attachment(reply = it) }
        val course = when (val hit = lmsQueries.findLmsCourse(campus.lms, args.lmsRef())) {
            is LmsCourseHit.Ok -> hit.course
            is LmsCourseHit.Error -> return Attachment(reply = hit.reply)
        }
        val brief = when (val hit = lmsQueries.findLmsActivity(campus.lms, course, args.lmsRef())) {
            is LmsActivityHit.Ok -> hit.activity
            is LmsActivityHit.Error -> return Attachment(reply = hit.reply)
        }
        val detail = if (brief.type == LmsActivityType.EXAM) brief else campus.lms.activityDetail(brief.id, brief)
        val uploads = (detail.uploads + detail.submissionList?.list.orEmpty().flatMap { it.uploads })
            .distinctBy { Triple(it.id, it.name, it.downloadUrl) }
        val key = args.argStr("file")?.trim().orEmpty()
        val matches = uploads.filter { it.id.toString() == key || it.name.equals(key, ignoreCase = true) }
            .ifEmpty { uploads.filter { key.isEmpty() || it.name.contains(key, ignoreCase = true) } }
        return when (matches.size) {
            0 -> Attachment(reply = ToolReply.notFound("file", key, uploads.map { it.name }))
            1 -> Attachment(matches.single())
            else -> Attachment(
                reply = "result: ambiguous_file; matches: ${matches.joinToString("; ") { "${it.name} (file=${it.id})" }}",
            )
        }
    }

    private suspend fun download(upload: LmsUpload): Pair<String, ByteArray> = documents.get("lms:${upload.id}:${upload.name}") {
        require(upload.size <= MAX_FILE_BYTES) { IosStrings.current.agentFileExceedsLmsLimit }
        upload.name to checkNotNull(campus.lms.uploadBytes(upload)) { IosStrings.current.agentAttachmentNoUrl }
    }

    private suspend fun readAttachment(args: JsonObject): String {
        val found = findAttachment(args)
        val upload = found.upload ?: return found.reply
        val (name, bytes) = download(upload)
        return read(name, bytes, args)
    }

    private suspend fun saveFile(args: JsonObject): String {
        val saved = when (args.argStr("source")) {
            "zyxf" -> saveIosMaterial(workspace, args.argInt("file_id")?.takeIf { it > 0 } ?: return ToolReply.missing("file_id"))
            "lms" -> {
                val found = findAttachment(args)
                val upload = found.upload ?: return found.reply
                val (name, bytes) = download(upload)
                IosFiles(workspace).save(name, upload.type.ifBlank { "application/octet-stream" }, bytes, DownloadedFile.CATEGORY_LMS)
            }
            else -> return ToolReply.badValue("source", "zyxf/lms")
        }
        return "ok: saved; file: ${saved.name}; where: 我的 → 下载管理" // l10n-ignore
    }

    private companion object {
        const val MAX_FILE_BYTES = 24L * 1024 * 1024
        const val LAST_MINUTE = 24 * 60 - 1
        val CLOCK = Regex("""(\d{1,2})[:：](\d{2})""")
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

/** 只留最近读的一份：模型翻页、检索都是接着读同一份，不用反复下载。 */
private class DocumentCache {
    private val lock = Mutex()
    private var key: String? = null
    private var document: Pair<String, ByteArray>? = null

    suspend fun get(key: String, load: suspend () -> Pair<String, ByteArray>): Pair<String, ByteArray> = lock.withLock {
        document?.takeIf { this.key == key } ?: load().also {
            this.key = key
            document = it
        }
    }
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
