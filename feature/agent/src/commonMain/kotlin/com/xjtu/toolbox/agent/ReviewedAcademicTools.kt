package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.CampusAuthenticationBlocked
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*
import kotlin.time.Clock

/** Account boundaries must stop the turn before cache fallback or a model retry. */
fun Throwable.checkAgentSessionFailure() {
    when (this) {
        is CancellationException, is SessionExpiredFailure -> throw this
        is AccountSwitchedFailure -> throw StaleSessionOperation()
    }
}

// These definitions are owned by the reviewed catalog, never by a broader feature module.
private val restrictedNames = setOf(PublicStudentInfoQuery.NAME, "todo", "get_todos", "add_todo", "complete_todo")

/** Sources have no authority to transmit results, mutate a calendar or store conversation history. */
class AcademicQueries(
    val schedule: suspend (String, JsonObject) -> ScheduleAgentResult,
    val grades: suspend (String?) -> AgentGradesResult,
    val welcome: (suspend (kotlinx.datetime.LocalDateTime) -> WelcomeFacts)? = null,
    calendar: (suspend (JsonObject) -> String)? = null,
    textbooks: (suspend (String?, String?) -> ScheduleAgentResult)? = null,
    notices: (suspend (JsonObject) -> ScheduleAgentResult)? = null,
    rooms: (suspend (JsonObject) -> ScheduleAgentResult)? = null,
    yellowPage: (suspend (String?, String?, Int) -> String)? = null,
    schoolCourses: (suspend (JsonObject) -> String)? = null,
    attendance: (suspend (Int) -> ScheduleAgentResult)? = null,
    fitness: (suspend (String?) -> String)? = null,
    coupons: (suspend (String?) -> String)? = null,
    library: (suspend (JsonObject) -> ScheduleAgentResult)? = null,
    card: (suspend (Int?, Boolean) -> ScheduleAgentResult)? = null,
    materials: (suspend (JsonObject) -> ScheduleAgentResult)? = null,
    faculty: (suspend (JsonObject) -> String)? = null,
    lms: (suspend (String, JsonObject) -> ScheduleAgentResult)? = null,
    appGuide: (() -> String)? = null,
    advisor: (() -> String)? = null,
    val settings: AgentAppSettings? = null,
    val modules: List<AgentTools> = emptyList(),
    activity: (suspend (JsonObject) -> String)? = null,
    publicProfile: (() -> com.xjtu.toolbox.hello.HelloProfile?)? = null,
    todoAccount: String? = null,
    internal val liveRoomStatus: Boolean = false,
    internal val calendarSharing: Boolean = false,
    cachedStudentInfo: (() -> com.xjtu.toolbox.profile.StudentInfoDoc?)? = null,
    internal val switchLibraryCampus: Boolean = false,
    readZyxfFile: (suspend (JsonObject) -> ScheduleAgentResult)? = null,
    internal val canReadFiles: Boolean = readZyxfFile != null,
    internal val canReadLmsAttachments: Boolean = false,
) {
    internal class Query(val title: String, val run: suspend (JsonObject) -> ScheduleAgentResult)
    internal val available = buildMap<String, Query> {
        put("get_schedule", Query("课表") { schedule("get_schedule", it) })
        put("get_exam_schedule", Query("考试") { schedule("get_exam_schedule", it) })
        put("get_grades", Query("成绩") { args -> grades(args.argStr("term")).let { ScheduleAgentResult(it.text, it.widget) } })
        if (calendar != null) put("get_calendar", Query("校历") { ScheduleAgentResult(calendar(it)) })
        if (textbooks != null) put("get_textbooks", Query("教材") { textbooks(it.argStr("course"), it.argStr("term")) })
        if (notices != null) put("get_notifications", Query("校内通知", notices))
        if (rooms != null) put("get_empty_rooms", Query("空教室", rooms))
        if (yellowPage != null) put("search_yellow_page", Query("校园黄页") {
            ScheduleAgentResult(yellowPage(it.argStr("query"), it.argStr("category"), it.argInt("limit") ?: 10))
        })
        if (schoolCourses != null) put("search_school_courses", Query("全校开课") {
            ScheduleAgentResult(schoolCourses(it))
        })
        if (attendance != null) put("get_attendance", Query("考勤") { attendance(it.argInt("limit") ?: 20) })
        if (fitness != null) put("get_fitness_score", Query("体测") { ScheduleAgentResult(fitness(it.argStr("year"))) })
        if (coupons != null) put("get_coupons", Query("加餐券") { ScheduleAgentResult(CouponAgentQuery.dispatch(it, coupons)) })
        if (library != null) put("get_library", Query("图书馆", library))
        if (card != null) put("get_card_info", Query("校园卡") { card(it.argInt("days"), it.argBool("detail") == true) })
        if (materials != null) put("list_zyxf", Query("学辅目录", materials))
        if (readZyxfFile != null) put("read_zyxf_file", Query("读取学辅文件", readZyxfFile))
        if (faculty != null) put("find_faculty", Query("教师主页") { ScheduleAgentResult(faculty(it)) })
        if (advisor != null) put("advisor_contact", Query("辅导员和班主任") { ScheduleAgentResult(advisor()) })
        if (publicProfile != null) put(PublicStudentInfoQuery.NAME, Query("公开学籍信息") {
            ScheduleAgentResult(PublicStudentInfoQuery.query(it, publicProfile, cachedStudentInfo))
        })
        if (!todoAccount.isNullOrBlank() && todoAccount != DEMO_ACCOUNT_ID) {
            put("todo", Query("本机待办标题和截止时间") { args ->
                ScheduleAgentResult(when {
                    "action" !in args -> ToolReply.missing("action")
                    args.size != 1 || args["action"] != JsonPrimitive("list") -> ToolReply.badValue("action", "list")
                    else -> agentTodoList(SelfTodoStore.open(todoAccount).filter {
                        it.source == "local" || it.source == "agent"
                    })
                })
            })
        }
        if (settings != null) put("app_setting", Query("应用设置") { ScheduleAgentResult(settings.query(it)) })
        if (activity != null) put("activity", Query("第二课堂活动查询") { args ->
            val action = args.argStr("action")
            ScheduleAgentResult(when {
                action == null -> ToolReply.missing("action")
                action !in ACTIVITY_READ_ACTIONS -> ToolReply.badValue("action", ACTIVITY_READ_ACTIONS.joinToString())
                else -> activity(args)
            })
        })
        if (lms != null) {
            put("get_lms", Query("思源课程和待办") { lms("get_lms", it) })
            put("get_lms_activity", Query("思源活动详情") { lms("get_lms_activity", it) })
        }
        put("search_campus_guide", Query("校园指南") { ScheduleAgentResult(campusGuideText(it)) })
        put("app_guide", Query("应用指南") {
            ScheduleAgentResult(appGuide?.invoke() ?: buildString {
                appendLine(disclosure)
                appendServiceDirectory()
            })
        })
        put("calculate", Query("计算器") { ScheduleAgentResult(agentCalculate(it.argStr("expression").orEmpty())) })
    }
    /** Capabilities genuinely backed by this session's bound queries. */
    val honoredCapabilities: Set<AgentCapability> get() = buildSet {
        if ("app_setting" in available) add(AgentCapability.APP_SETTINGS)
        if ("add_schedule_event" in available) add(AgentCapability.SCHEDULE_EVENT_WRITE)
        if ("save_file" in available) add(AgentCapability.FILE_SAVE)
        if ("read_current_page" in available) add(AgentCapability.PAGE_CONTEXT)
    }

    /** Whether a preview-card post module (`propose_post`) is registered for this session. */
    val allowsPostProposal: Boolean by lazy {
        modules.any { module ->
            Json.parseToJsonElement(module.toolDefinitions).jsonArray.any {
                AgentToolDeck.nameOf(it.jsonObject) == AgentPostCard.TOOL
            }
        }
    }

    /** Hosts check capabilities before dispatch and deliver widgets through their caller’s sink. */
    suspend fun executeOrNull(name: String, args: JsonObject): ScheduleAgentResult? =
        available[name]?.run?.invoke(args)

    // A new binding is created for each account session. Only the reviewed host needs this
    // memory-only fallback. Android's own grades callback already manages its cache.
    private data class GradeReply(val term: String?, val asOf: Long, val text: String)
    private val lastGrades = MutableStateFlow<GradeReply?>(null)

    internal suspend fun executeReviewed(name: String, args: JsonObject, current: () -> Boolean): ScheduleAgentResult {
        if (name != "get_grades") return requireNotNull(executeOrNull(name, args))
        suspend fun checkTurn() {
            currentCoroutineContext().ensureActive()
            if (!current()) throw StaleSessionOperation()
        }
        val term = args.argStr("term")
        // Only omission means all terms. An empty substring would match every grade.
        if ("term" in args && ((args["term"] as? JsonPrimitive)?.isString != true || term.isNullOrBlank())) {
            return ScheduleAgentResult(ToolReply.badValue("term", "2024-2025-1"))
        }
        val result = try {
            requireNotNull(executeOrNull(name, args))
        } catch (failure: Exception) {
            if (failure is SessionExpiredFailure || failure is AccountSwitchedFailure ||
                failure is CampusAuthenticationBlocked || failure is SiteAuthenticationDeferred) {
                lastGrades.value = null
                throw failure
            }
            failure.checkAgentSessionFailure()
            checkTurn()
            val previous = lastGrades.value?.takeIf { it.term == term } ?: throw failure
            return ScheduleAgentResult(ToolReply.stale(agentAsOf(previous.asOf), previous.text))
        }
        checkTurn()
        // A live empty report supersedes the previous match. Never replay a widget as live.
        lastGrades.value = if (result.widget is GradeWidget)
            GradeReply(term, Clock.System.now().toEpochMilliseconds(), result.text) else null
        return result
    }

    private val featureLabels by lazy {
        modules.flatMap { module ->
            Json.parseToJsonElement(module.toolDefinitions).jsonArray.mapNotNull {
                AgentToolDeck.nameOf(it.jsonObject)?.takeUnless { name -> name in restrictedNames }
                    ?.let { name -> agentToolLabel(name).removeSuffix("…") }
            }
        }.distinct()
    }
    val disclosure: String get() = "可用工具有" + (available.values.map { it.title } + featureLabels).joinToString("、") + "。每次发送工具结果前请确认。"
}

// Background insights have no confirmation UI. Only public lookups can be exposed there.
private val publicAcademicReads = setOf(
    "get_calendar", "get_notifications", "get_empty_rooms", "search_yellow_page",
    "search_school_courses", "find_faculty", "search_campus_guide", "calculate",
)

// Only built-in queries with read-only dispatch are eligible. New tools must opt in here.
private val reviewedAcademicReads = publicAcademicReads + setOf(
    "get_schedule", "get_exam_schedule", "get_grades", "get_textbooks",
    "get_attendance", "get_fitness_score", "get_coupons", "get_library", "get_card_info",
    "list_zyxf", "read_zyxf_file", "advisor_contact", PublicStudentInfoQuery.NAME,
    "todo", "activity", "get_lms", "get_lms_activity", "app_guide",
)

private class AcademicToolSet(
    private val queries: AcademicQueries,
    private val navigate: (suspend (AppRoute) -> Boolean)?,
    private val current: () -> Boolean,
) : AgentTools {
    // Parallel calls can contribute results to the same model request. Keep the guards
    // for subsequent requests too, since the whole tool history is resent within a turn.
    private val guards = MutableStateFlow<List<suspend () -> Unit>>(emptyList())
    suspend fun checkResults() {
        for (guard in guards.value) guard()
    }

    override val toolDefinitions by lazy {
        val all = Json.parseToJsonElement(agentToolDefinitions(
            buildSet {
                if (navigate != null) add(AgentCapability.OPEN_PAGE)
                if ("app_setting" in queries.available) add(AgentCapability.APP_SETTINGS)
            },
            settings = queries.settings, readFiles = queries.canReadFiles, systemCalendar = queries.calendarSharing, roomLocation = false,
            liveRoomStatus = queries.liveRoomStatus, switchLibraryCampus = queries.switchLibraryCampus, readOnlyActivities = "activity" in queries.available,
            readLmsAttachments = queries.canReadLmsAttachments,
        )).jsonArray
        val definitions = all.filter {
            val name = AgentToolDeck.nameOf(it.jsonObject)
            name !in restrictedNames && (name in queries.available || (navigate != null && name == "open_page"))
        }.toMutableList()
        if (PublicStudentInfoQuery.NAME in queries.available) definitions.add(PublicStudentInfoQuery.definition)
        if ("todo" in queries.available) definitions.add(agentTool(
            "todo", "只读当前账号本机未完成的个人待办标题和截止时间，不含思源学堂待办。",
            agentParams("action" to agentEnumProp("查看未完成待办", "list"), required = listOf("action")),
        ))
        JsonArray(definitions).toString()
    }
    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        if (toolName != "app_setting" || toolName !in queries.available) return null
        return queries.settings?.approval(Json.parseToJsonElement(argsJson).jsonObject, context)
    }

    override fun rateLimitKeyOf(toolName: String) = agentToolSite(toolName)
    override fun isExternalSource(toolName: String) = toolName in queries.available && agentToolSite(toolName) != null

    override suspend fun execute(name: String, argsJson: String): String {
        val args = Json.parseToJsonElement(argsJson).jsonObject
        if (name == "open_page" && navigate != null) {
            return agentOpenPage(args.argStr("page"), rejection = "page_not_opened", navigate = navigate)
        }
        val (text, widget, check) = queries.executeReviewed(name, args, current)
        if (check != null) guards.update { it + check }
        if (widget != null) currentCoroutineContext()[AgentCallSink]?.widgets?.add(widget)
        return text
    }
}

/** Wrap the entire catalog so feature modules cannot bypass per-turn ownership and review. */
internal class ReviewedAcademicTools private constructor(
    private val academic: AcademicToolSet,
    queries: AcademicQueries,
    private val current: () -> Boolean,
    private val approve: (suspend (String) -> Boolean)?,
    private val readOnly: Boolean = false,
    private val delegate: AgentTools = if (readOnly) academic else CompositeAgentTools(academic, queries.modules),
) : AgentTools by delegate, ToolResultReview {
    private val boundQueries = queries.available.keys
    private val switchesCampus = queries.switchLibraryCampus
    private val allowedReads = if (approve == null) publicAcademicReads else reviewedAcademicReads

    constructor(
        queries: AcademicQueries,
        current: () -> Boolean,
        navigate: (suspend (AppRoute) -> Boolean)? = null,
        approve: suspend (String) -> Boolean,
    ) : this(AcademicToolSet(queries, navigate, current), queries, current, approve)

    companion object {
        fun readOnly(queries: AcademicQueries, current: () -> Boolean, approve: (suspend (String) -> Boolean)?) =
            ReviewedAcademicTools(AcademicToolSet(queries, null, current), queries, current, approve, readOnly = true)
    }

    override val toolDefinitions by lazy {
        JsonArray(Json.parseToJsonElement(delegate.toolDefinitions).jsonArray.filterNot {
            val name = AgentToolDeck.nameOf(it.jsonObject)
            (name in restrictedNames && name !in boundQueries) ||
                (readOnly && (name !in allowedReads || name == "get_library" && switchesCampus))
        }).toString()
    }

    private val exposed by lazy {
        Json.parseToJsonElement(toolDefinitions).jsonArray.mapNotNull { AgentToolDeck.nameOf(it.jsonObject) }.toSet()
    }

    private suspend fun checkOwner() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw StaleSessionOperation()
    }

    override suspend fun execute(name: String, argsJson: String): String {
        checkOwner()
        require(name in exposed)
        val text = try {
            delegate.execute(name, argsJson)
        } catch (failure: Exception) {
            failure.checkAgentSessionFailure()
            checkOwner()
            error("查询失败，请到对应页面刷新后再试")
        }
        checkOwner()
        return text
    }

    override suspend fun beforeSend(history: List<JsonElement>) {
        checkOwner()
        val results = history.mapNotNull { element ->
            val message = element.jsonObject
            if (message["role"]?.jsonPrimitive?.content != "tool") return@mapNotNull null
            message.getValue("content").jsonPrimitive.content
        }
        if (results.isEmpty()) return
        academic.checkResults()
        checkOwner()
        val review = approve ?: return // The public-only catalog still runs ownership guards above.
        if (!review(results.joinToString("\n\n"))) throw CancellationException("已取消发送查询结果")
        checkOwner()
        academic.checkResults()
        checkOwner()
    }
}

/** Background insights can only use public lookups. Personal queries require a review for every send. */
fun readOnlyAcademicTools(
    queries: AcademicQueries,
    current: () -> Boolean,
): AgentTools = ReviewedAcademicTools.readOnly(queries, current, null)

fun readOnlyAcademicTools(
    queries: AcademicQueries,
    current: () -> Boolean,
    approve: suspend (String) -> Boolean,
): AgentTools = ReviewedAcademicTools.readOnly(queries, current, approve)

/** Direct card-button action entry point shared across hosts; model calls still go through [ReviewedAcademicTools]. */
fun cardActionTools(
    queries: () -> AcademicQueries?,
    current: () -> Boolean,
    publishPost: suspend (String) -> String,
): AgentTools = object : AgentTools {
    override val toolDefinitions: String = "[]"
    override fun rateLimitKeyOf(toolName: String): String? = agentToolSite(toolName)
    override suspend fun execute(name: String, argsJson: String): String {
        if (!current()) throw StaleSessionOperation()
        val bound = queries() ?: return ToolReply.notFound("tool", name)
        val args = runCatching { com.xjtu.toolbox.util.AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }
            .getOrElse { return ToolReply.badFormat("args", "json_object") }
        val reply = when (name) {
            AgentPostCard.TOOL -> {
                if (!bound.allowsPostProposal) ToolReply.notFound("tool", name)
                else publishPost(argsJson)
            }
            "add_schedule_event" -> bound.executeOrNull("add_schedule_event", args)?.text ?: ToolReply.notFound("tool", name)
            "save_file" -> bound.executeOrNull("save_file", args)?.text ?: ToolReply.notFound("tool", name)
            else -> ToolReply.notFound("tool", name)
        }
        if (!current()) throw StaleSessionOperation()
        return reply
    }
}
