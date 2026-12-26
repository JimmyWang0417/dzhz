package com.xjtu.toolbox.agent

import androidx.compose.ui.graphics.toArgb
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.CampusAuthenticationBlocked
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.SelfTodoHooks
import com.xjtu.toolbox.inbox.SelfTodoRules
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.CourseColors
import com.xjtu.toolbox.ui.components.PidaiPageContext
import com.xjtu.toolbox.util.formatTwoDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*
import kotlin.time.Clock

/** Account boundaries must stop the turn before cache fallback or a model retry. */
fun Throwable.checkAgentSessionFailure() {
    when (this) {
        is CancellationException, is SessionExpiredFailure -> throw this
        is AccountSwitchedFailure -> throw StaleSessionOperation()
    }
}

internal val ACTIVITY_WRITE_ACTIONS = listOf("apply", "cancel")

// These definitions are owned by the reviewed catalog, never by a broader feature module.
private val restrictedNames = setOf(
    PublicStudentInfoQuery.NAME,
    "todo", "get_todos", "add_todo", "complete_todo",
    "preference",
    "add_schedule_event",
    "read_current_page",
    "save_file",
    "activity",
)

private val SCHEDULE_HHMM = Regex("""^(\d{1,2}):(\d{2})$""")

private fun parseScheduleMinutes(raw: String): Int? {
    val match = SCHEDULE_HHMM.matchEntire(raw.trim()) ?: return null
    val hour = match.groupValues[1].toIntOrNull() ?: return null
    val minute = match.groupValues[2].toIntOrNull() ?: return null
    return if (hour in 0..23 && minute in 0..59) hour * 60 + minute else null
}

/** 校验 `add_schedule_event` 的标题、日期与起止钟点，供宿主写入与确认弹窗共用。 */
sealed interface ScheduleEventInput {
    class Invalid(val reply: String) : ScheduleEventInput
    class Valid(
        val title: String,
        val date: LocalDate,
        val startMinute: Int,
        val endMinute: Int,
        val location: String?,
        val note: String?,
        val weeks: String?,
        val force: Boolean,
    ) : ScheduleEventInput
}

fun parseAgentScheduleEventInput(args: JsonObject): ScheduleEventInput {
    val name = args.argStr("title")?.trim()?.takeIf { it.isNotBlank() }
        ?: return ScheduleEventInput.Invalid(ToolReply.missing("title"))
    val day = args.argStr("date")?.trim()?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?: return ScheduleEventInput.Invalid(ToolReply.badFormat("date", "yyyy-MM-dd"))
    val startMin = args.argStr("start")?.let(::parseScheduleMinutes)
        ?: return ScheduleEventInput.Invalid(ToolReply.badFormat("start", "HH:mm"))
    val rawEnd = args.argStr("end")?.trim()?.takeIf { it.isNotEmpty() }
    val endMin = if (rawEnd != null) {
        parseScheduleMinutes(rawEnd) ?: return ScheduleEventInput.Invalid(ToolReply.badFormat("end", "HH:mm"))
    } else {
        startMin + 60
    }
    if (endMin <= startMin || endMin >= 24 * 60) {
        return ScheduleEventInput.Invalid(ToolReply.outOfRange("end", "> start"))
    }
    return ScheduleEventInput.Valid(
        title = name,
        date = day,
        startMinute = startMin,
        endMinute = endMin,
        location = args.argStr("location"),
        note = args.argStr("note"),
        weeks = args.argStr("weeks"),
        force = args.argBool("force") == true,
    )
}

/** 读取当前正在显示的页面快照（[PidaiPageContext]），按需附带截图。 */
suspend fun readAgentCurrentPage(
    args: JsonObject,
    imageDataUri: (String) -> String? = { null },
    describe: () -> Pair<String, String>? = PidaiPageContext::describe,
    screenshot: () -> String? = { PidaiPageContext.screenshot },
    captureScreenshot: (suspend () -> String?)? = null,
): String {
    val (title, body) = describe() ?: return ToolReply.empty("current_page")
    val shot = screenshot()
    val sent = if (args.argBool("screenshot") == true) shot?.let(imageDataUri) ?: captureScreenshot?.invoke() else null
    if (sent != null) currentCoroutineContext()[AgentCallSink]?.images?.add(sent)
    return "page: $title\n$body\nscreenshot: " + when {
        sent != null -> "attached"
        shot != null || captureScreenshot != null -> "available"
        else -> "none"
    }
}

private fun formatMinutes(minutes: Int): String =
    "${formatTwoDigits(minutes / 60)}:${formatTwoDigits(minutes % 60)}"

private sealed interface TodoAddInput {
    class Invalid(val reply: String) : TodoAddInput
    class Valid(
        val title: String,
        val due: Pair<String, Boolean>?,
        val level: Int,
        val note: String,
        val colorArgb: Int?,
    ) : TodoAddInput
}

private fun parseTodoAddInput(args: JsonObject): TodoAddInput {
    val name = args.argStr("title")?.trim()?.takeIf { it.isNotBlank() }
        ?: return TodoAddInput.Invalid(ToolReply.missing("title"))
    val rawDue = args.argStr("due")?.trim()?.takeIf { it.isNotBlank() }
    val parsedDue = rawDue?.let {
        SelfTodoRules.parseDue(it) ?: return TodoAddInput.Invalid(ToolReply.badFormat("due", "yyyy-MM-dd 或 yyyy-MM-dd HH:mm"))
    }
    val level = when (args.argStr("priority")?.trim()?.lowercase()) {
        null, "", "none" -> InboxRules.IMPORTANCE_NONE
        "low" -> InboxRules.IMPORTANCE_LOW
        "medium" -> InboxRules.IMPORTANCE_MEDIUM
        "high" -> InboxRules.IMPORTANCE_HIGH
        else -> return TodoAddInput.Invalid(ToolReply.badValue("priority", "none/low/medium/high"))
    }
    val argb = args.argStr("color")?.trim()?.takeIf { it.isNotBlank() }?.let {
        CourseColors.parseHex(it)?.toArgb() ?: return TodoAddInput.Invalid(ToolReply.badFormat("color", "#RRGGBB"))
    }
    return TodoAddInput.Valid(name, parsedDue, level, args.argStr("note").orEmpty(), argb)
}

private fun addTodoForAccount(accountId: String, args: JsonObject): String {
    val parsed = when (val input = parseTodoAddInput(args)) {
        is TodoAddInput.Invalid -> return input.reply
        is TodoAddInput.Valid -> input
    }
    val todo = SelfTodoStore.create(
        title = parsed.title,
        content = parsed.note,
        dueDate = parsed.due?.first,
        source = "agent",
        allDay = parsed.due?.second == true,
        colorArgb = parsed.colorArgb,
        account = accountId,
    ) ?: return ToolReply.failed("add_todo", "empty_title")
    if (parsed.level != InboxRules.IMPORTANCE_NONE) {
        InboxStore.setImportance(SelfTodoRules.inboxId(todo.id), parsed.level, accountId)
    }
    val dueText = SelfTodoRules.dueText(todo)
    val reminder = when {
        dueText == null -> "无（没有截止）"
        SelfTodoHooks.onChanged != null -> "截止前 48 小时推一次（撞上 0–7 点顺延到 7 点）"
        else -> "仅保存在待办列表（当前端未开启截止推送）"
    }
    return "ok: added; title: ${todo.title}; due: ${dueText ?: "none"}; reminder: $reminder"
}

private fun openLocalTodos(accountId: String) =
    SelfTodoStore.open(accountId).filter { it.source == "local" || it.source == "agent" }

private fun completeTodoForAccount(accountId: String, title: String?): String {
    val key = title?.trim()?.takeIf { it.isNotBlank() } ?: return ToolReply.missing("title")
    val open = openLocalTodos(accountId)
    val hits = open.filter { it.title.contains(key, ignoreCase = true) }
    return when {
        hits.isEmpty() -> ToolReply.notFound("todo", key, open.take(8).map { it.title })
        hits.size > 1 -> "error: ambiguous_match; param: title; candidates: ${hits.take(8).joinToString("；") { it.title }}"
        else -> {
            val target = hits.single()
            SelfTodoStore.complete(target.id, account = accountId)
            "ok: completed; title: ${target.title}"
        }
    }
}

private fun preferenceApproval(args: JsonObject): ToolApproval? {
    if (args.argStr("action")?.trim() == "list") return null
    val key = args.argStr("key").orEmpty().trim()
    val value = args.argStr("value").orEmpty().trim()
    if (key.isEmpty()) return null
    if (value.isEmpty()) {
        return ToolApproval("允许小岱忘掉这条偏好？", "忘掉：$key", ToolApproval.Kind.PERSISTENT)
    }
    val oldKey = args.argStr("old_key").orEmpty().trim()
    val renameNote = if (oldKey.isNotEmpty() && oldKey != key) "（替换「$oldKey」）" else ""
    return ToolApproval(
        "允许小岱记住这条偏好？",
        "$key：$value$renameNote\n之后每段对话都会带上它。",
        ToolApproval.Kind.PERSISTENT,
    )
}

private fun todoApproval(accountId: String, allowTodoWrite: Boolean, args: JsonObject): ToolApproval? {
    if (!allowTodoWrite) return null
    return when (args.argStr("action")) {
        "add" -> {
            val parsed = parseTodoAddInput(args) as? TodoAddInput.Valid ?: return null
            val due = parsed.due?.first?.let {
                args.argStr("due")?.trim()?.takeIf { raw -> raw.isNotEmpty() } ?: it
            }.orEmpty()
            ToolApproval(
                "允许小岱添加这条待办？",
                buildString {
                    append(parsed.title)
                    if (due.isNotEmpty()) append("\n截止：$due")
                    if (parsed.note.isNotBlank()) append("\n备注：${parsed.note.trim()}")
                },
                ToolApproval.Kind.PERSISTENT,
            )
        }
        "done" -> {
            val key = args.argStr("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val hits = openLocalTodos(accountId).filter { it.title.contains(key, ignoreCase = true) }
            val target = hits.singleOrNull() ?: return null
            ToolApproval("允许小岱将待办标为完成？", target.title, ToolApproval.Kind.PERSISTENT)
        }
        else -> null
    }
}

private fun scheduleEventApproval(args: JsonObject): ToolApproval? {
    val parsed = parseAgentScheduleEventInput(args) as? ScheduleEventInput.Valid ?: return null
    val timeText = "${formatMinutes(parsed.startMinute)}-${formatMinutes(parsed.endMinute)}"
    return ToolApproval(
        if (parsed.force) "允许小岱强制添加日程（忽略冲突）？" else "允许小岱添加这条日程？",
        buildString {
            append("${parsed.title}\n${parsed.date} $timeText")
            parsed.location?.trim()?.takeIf { it.isNotEmpty() }?.let { append("\n地点：$it") }
            parsed.weeks?.trim()?.takeIf { it.isNotEmpty() }?.let { append("\n周次：$it") }
            parsed.note?.trim()?.takeIf { it.isNotEmpty() }?.let { append("\n备注：$it") }
        },
        ToolApproval.Kind.PERSISTENT,
    )
}

private fun saveFileApproval(args: JsonObject): ToolApproval? = when (args.argStr("source")) {
    "zyxf" -> {
        val id = args.argInt("file_id")?.takeIf { it > 0 } ?: return null
        ToolApproval("允许小岱保存这个学辅文件？", "学辅文件 ID：$id\n将打开系统保存对话框。", ToolApproval.Kind.PERSISTENT)
    }
    "lms" -> {
        val label = listOfNotNull(
            args.argStr("course")?.takeIf { it.isNotBlank() } ?: args.argInt("course_id")?.let { "课程 #$it" },
            args.argStr("activity")?.takeIf { it.isNotBlank() } ?: args.argInt("activity_id")?.let { "活动 #$it" },
            args.argStr("file")?.takeIf { it.isNotBlank() },
        ).joinToString(" / ").ifBlank { "思源附件" }
        ToolApproval("允许小岱保存这个思源附件？", "$label\n将打开系统保存对话框。", ToolApproval.Kind.PERSISTENT)
    }
    else -> null
}

private fun activityApproval(allowActivityWrite: Boolean, args: JsonObject): ToolApproval? {
    if (!allowActivityWrite) return null
    val action = args.argStr("action") ?: return null
    if (action !in ACTIVITY_WRITE_ACTIONS) return null
    val id = args.argStr("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val verb = if (action == "apply") "报名" else "取消报名"
    return ToolApproval(
        "允许小岱${verb}该活动？",
        "活动 ID：$id\n操作：$verb（智慧社区第二课堂）\n仅在你确认后才会提交。",
        ToolApproval.Kind.PERSISTENT,
    )
}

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
    settings: (suspend (JsonObject) -> String)? = null,
    val modules: List<AgentTools> = emptyList(),
    activity: (suspend (JsonObject) -> String)? = null,
    private val activityWrite: (suspend (action: String, id: String) -> String)? = null,
    publicProfile: (() -> com.xjtu.toolbox.hello.HelloProfile?)? = null,
    internal val todoAccount: String? = null,
    internal val allowTodoWrite: Boolean = false,
    internal val liveRoomStatus: Boolean = false,
    internal val calendarSharing: Boolean = false,
    internal val hasRoomLocation: Boolean = false,
    cachedStudentInfo: (() -> com.xjtu.toolbox.profile.StudentInfoDoc?)? = null,
    memory: AgentMemory? = null,
    addScheduleEvent: (suspend (JsonObject) -> String)? = null,
    readCurrentPage: (suspend (JsonObject) -> String)? = null,
    saveFile: (suspend (JsonObject) -> String)? = null,
    internal val switchLibraryCampus: Boolean = false,
    readZyxfFile: (suspend (JsonObject) -> ScheduleAgentResult)? = null,
    internal val canReadFiles: Boolean = readZyxfFile != null,
    internal val canReadLmsAttachments: Boolean = false,
) {
    private val validTodoAccount = todoAccount?.takeIf { it.isNotBlank() && it != DEMO_ACCOUNT_ID }
    internal val canWriteTodo = validTodoAccount != null && allowTodoWrite
    internal val canWriteActivity = activity != null && activityWrite != null
    private val readOnlyCopy by lazy {
        AcademicQueries(
            schedule = schedule,
            grades = grades,
            welcome = welcome,
            calendar = calendar,
            textbooks = textbooks,
            notices = notices,
            rooms = rooms,
            yellowPage = yellowPage,
            schoolCourses = schoolCourses,
            attendance = attendance,
            fitness = fitness,
            coupons = coupons,
            library = library,
            card = card,
            materials = materials,
            faculty = faculty,
            lms = lms,
            appGuide = appGuide,
            advisor = advisor,
            settings = null,
            modules = modules,
            activity = activity,
            activityWrite = null,
            publicProfile = null,
            todoAccount = todoAccount,
            allowTodoWrite = false,
            liveRoomStatus = liveRoomStatus,
            calendarSharing = calendarSharing,
            hasRoomLocation = hasRoomLocation,
            cachedStudentInfo = null,
            memory = null,
            addScheduleEvent = null,
            readCurrentPage = null,
            saveFile = null,
            switchLibraryCampus = switchLibraryCampus,
            readZyxfFile = readZyxfFile,
            canReadFiles = canReadFiles,
        )
    }

    internal fun asReadOnly(): AcademicQueries = readOnlyCopy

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
        if (memory != null) put("preference", Query("用户偏好读写") { args ->
            ScheduleAgentResult(memory.handleTool(args))
        })
        if (validTodoAccount != null) {
            val title = if (canWriteTodo) "本机待办查询与管理" else "本机待办标题和截止时间"
            put("todo", Query(title) { args ->
                val action = args.argStr("action")
                ScheduleAgentResult(when {
                    !canWriteTodo -> when {
                        "action" !in args -> ToolReply.missing("action")
                        args.size != 1 || args["action"] != JsonPrimitive("list") -> ToolReply.badValue("action", "list")
                        else -> agentTodoList(openLocalTodos(validTodoAccount))
                    }
                    action == null -> ToolReply.missing("action")
                    action == "list" -> agentTodoList(openLocalTodos(validTodoAccount)) { todo ->
                        val data = InboxStore.load(validTodoAccount)
                        InboxRules.importanceLabel(InboxRules.importanceOf(data, SelfTodoRules.inboxId(todo.id)))
                            ?.let { append("｜$it") }
                        if (todo.content.isNotBlank()) append("｜备注 ${todo.content.take(40)}")
                    }
                    action == "add" -> addTodoForAccount(validTodoAccount, args)
                    action == "done" -> completeTodoForAccount(validTodoAccount, args.argStr("title"))
                    else -> ToolReply.badValue("action", "list, add, done")
                })
            })
        }
        if (addScheduleEvent != null) put("add_schedule_event", Query("添加自建日程") { ScheduleAgentResult(addScheduleEvent(it)) })
        if (readCurrentPage != null) put("read_current_page", Query("读取当前页面") { ScheduleAgentResult(readCurrentPage(it)) })
        if (saveFile != null) put("save_file", Query("保存文件") { ScheduleAgentResult(saveFile(it)) })
        if (settings != null) put("app_setting", Query("应用设置") { ScheduleAgentResult(settings(it)) })
        if (activity != null) {
            val allowedActions = if (canWriteActivity) ACTIVITY_READ_ACTIONS + ACTIVITY_WRITE_ACTIONS else ACTIVITY_READ_ACTIONS
            val title = if (canWriteActivity) "第二课堂活动查询与报名" else "第二课堂活动查询"
            put("activity", Query(title) { args ->
                val action = args.argStr("action")
                ScheduleAgentResult(when {
                    action == null -> ToolReply.missing("action")
                    action !in allowedActions -> ToolReply.badValue("action", allowedActions.joinToString())
                    action in ACTIVITY_WRITE_ACTIONS -> {
                        val id = args.argStr("id")?.trim()?.takeIf { it.isNotEmpty() }
                            ?: return@Query ScheduleAgentResult(ToolReply.missing("id"))
                        requireNotNull(activityWrite)(action, id)
                    }
                    else -> activity(args)
                })
            })
        }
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
        if (canWriteActivity) add(AgentCapability.SS_ACTIVITY)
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

    /** Direct user-clicked card action (`PlanWidget` adding a todo item). */
    suspend fun executeTodoAdd(args: JsonObject): String? {
        if (!canWriteTodo || validTodoAccount == null) return null
        return addTodoForAccount(validTodoAccount, args)
    }

    /** Direct user-clicked card action (`ActivityConfirmWidget` with explicit confirmation). */
    suspend fun executeConfirmedActivity(args: JsonObject): String? {
        val writer = activityWrite ?: return null
        if (!canWriteActivity) return null
        val action = args.argStr("action") ?: return ToolReply.missing("action")
        if (action !in ACTIVITY_WRITE_ACTIONS) return ToolReply.badValue("action", ACTIVITY_WRITE_ACTIONS.joinToString())
        val id = args.argStr("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return ToolReply.missing("id")
        return writer(action, id)
    }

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

internal interface ToolResultReview {
    suspend fun beforeSend(history: List<JsonElement>)
}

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
                addAll(queries.honoredCapabilities)
            },
            settingKeys = AgentAppSettings.keys, readFiles = queries.canReadFiles, systemCalendar = queries.calendarSharing, roomLocation = queries.hasRoomLocation,
            liveRoomStatus = queries.liveRoomStatus, switchLibraryCampus = queries.switchLibraryCampus,
            readOnlyActivities = "activity" in queries.available && !queries.canWriteActivity,
            readLmsAttachments = queries.canReadLmsAttachments,
        )).jsonArray
        val definitions = all.filter {
            val name = AgentToolDeck.nameOf(it.jsonObject)
            name !in restrictedNames && (name in queries.available || (navigate != null && name == "open_page"))
        }.toMutableList()
        if (PublicStudentInfoQuery.NAME in queries.available) definitions.add(PublicStudentInfoQuery.definition)
        if ("preference" in queries.available) {
            all.firstOrNull { AgentToolDeck.nameOf(it.jsonObject) == "preference" }?.let(definitions::add)
        }
        if ("add_schedule_event" in queries.available) {
            all.firstOrNull { AgentToolDeck.nameOf(it.jsonObject) == "add_schedule_event" }?.let(definitions::add)
        }
        if ("read_current_page" in queries.available) {
            all.firstOrNull { AgentToolDeck.nameOf(it.jsonObject) == "read_current_page" }?.let(definitions::add)
        }
        if ("save_file" in queries.available) {
            all.firstOrNull { AgentToolDeck.nameOf(it.jsonObject) == "save_file" }?.let(definitions::add)
        }
        if ("activity" in queries.available) {
            all.firstOrNull { AgentToolDeck.nameOf(it.jsonObject) == "activity" }?.let(definitions::add)
        }
        if ("todo" in queries.available) {
            definitions.add(
                if (queries.canWriteTodo) {
                    agentTool(
                        "todo",
                        "用户自己的待办（「消息 → 待办」）：list 列出未完成的（含本机和助手创建的），add 记一条，done 标完成。不含作业截止等学校事务。",
                        agentParams(
                            "action" to agentEnumProp("list / add / done。", "list", "add", "done"),
                            "title" to agentStrProp("add：要做的事；done：标题关键词，多条匹配时返回候选。"),
                            "due" to agentStrProp("add 的截止：yyyy-MM-dd（当天 23:59）或 yyyy-MM-dd HH:mm。缺省：无截止。"),
                            "note" to agentStrProp("add 的备注。"),
                            "priority" to agentEnumProp("add 的重要程度，只做标注。缺省：none。", "none", "low", "medium", "high"),
                            "color" to agentStrProp("add 的图标色 #RRGGBB。缺省：绿。"),
                            required = listOf("action"),
                        ),
                    )
                } else {
                    agentTool(
                        "todo", "只读当前账号本机未完成的个人待办标题和截止时间，不含思源学堂待办。",
                        agentParams("action" to agentEnumProp("查看未完成待办", "list"), required = listOf("action")),
                    )
                },
            )
        }
        JsonArray(definitions).toString()
    }
    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        if (toolName !in queries.available) return null
        val args = runCatching { Json.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrNull() ?: return null
        return when (toolName) {
            "app_setting" -> AgentAppSettings.approval(args)
            "preference" -> preferenceApproval(args)
            "todo" -> queries.todoAccount?.let { todoApproval(it, queries.canWriteTodo, args) }
            "add_schedule_event" -> scheduleEventApproval(args)
            "save_file" -> saveFileApproval(args)
            "activity" -> activityApproval(queries.canWriteActivity, args)
            else -> null
        }
    }

    override fun rateLimitKeyOf(toolName: String) = agentToolSite(toolName)
    override fun isExternalSource(toolName: String) =
        toolName in queries.available && (agentToolSite(toolName) != null || toolName == "read_current_page")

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
    private val approve: suspend (String) -> Boolean,
    private val delegate: AgentTools = CompositeAgentTools(academic, queries.modules),
) : AgentTools by delegate, ToolResultReview {
    private val boundQueries = queries.available.keys

    constructor(
        queries: AcademicQueries,
        current: () -> Boolean,
        navigate: (suspend (AppRoute) -> Boolean)? = null,
        approve: suspend (String) -> Boolean,
    ) : this(AcademicToolSet(queries, navigate, current), queries, current, approve)

    override val toolDefinitions by lazy {
        JsonArray(Json.parseToJsonElement(delegate.toolDefinitions).jsonArray.filterNot {
            val name = AgentToolDeck.nameOf(it.jsonObject)
            name in restrictedNames && name !in boundQueries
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
        // propose_post is display-only in AgentRunner; publishing happens only from PostWidget via host.interactiveTools.
        require(name != AgentPostCard.TOOL)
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
        if (!approve(results.joinToString("\n\n"))) throw CancellationException("已取消发送查询结果")
        checkOwner()
        academic.checkResults()
        checkOwner()
    }
}

/** Public read-only view of [ReviewedAcademicTools] for non-interactive hosts such as insight cards. */
fun readOnlyAcademicTools(
    queries: AcademicQueries,
    current: () -> Boolean,
): AgentTools = ReviewedAcademicTools(
    queries = queries.asReadOnly(),
    current = current,
    navigate = null,
    approve = { false },
)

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
            "add_todo" -> bound.executeTodoAdd(args) ?: ToolReply.notFound("tool", name)
            "add_schedule_event" -> bound.executeOrNull("add_schedule_event", args)?.text ?: ToolReply.notFound("tool", name)
            "save_file" -> bound.executeOrNull("save_file", args)?.text ?: ToolReply.notFound("tool", name)
            "activity" -> {
                if (args.argBool(USER_CONFIRMED_ARG) != true) ToolReply.failed("activity", "needs_user_approval")
                else bound.executeConfirmedActivity(args) ?: ToolReply.notFound("tool", name)
            }
            else -> ToolReply.notFound("tool", name)
        }
        if (!current()) throw StaleSessionOperation()
        return reply
    }
}


