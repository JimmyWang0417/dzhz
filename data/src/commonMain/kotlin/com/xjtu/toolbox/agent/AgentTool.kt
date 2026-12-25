package com.xjtu.toolbox.agent

import com.xjtu.toolbox.zyxf.ZyxfAgentQuery
import com.xjtu.toolbox.zyxf.ZyxfApi
import com.xjtu.toolbox.zyxf.search
import com.xjtu.toolbox.zyxf.listFolder
import com.xjtu.toolbox.zyxf.breadcrumb
import com.xjtu.toolbox.zyxf.download
import com.xjtu.toolbox.zyxf.readBytes
import kotlinx.serialization.json.jsonObject
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.add
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.card.AppCampusCardSource

import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.emptyroom.StudySeatStore
import com.xjtu.toolbox.schedule.AppSchoolCourseSource
import com.xjtu.toolbox.util.toKx
import com.xjtu.toolbox.lms.agentLabel
import com.xjtu.toolbox.lms.agentTimeText
import com.xjtu.toolbox.lms.dueRaw

import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.readAs
import com.xjtu.toolbox.schedule.writeAs
import com.xjtu.toolbox.score.ScoreReportApi
import com.xjtu.toolbox.schedule.XjtuTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * 暴露给 Agent 的工具注册表 —— 工具层的**取数那半边**。
 *
 * 工具层现在切成三块（见 `core/.../agent/`）：
 * - **纯逻辑**（工具定义表、schema 构造器、算表达式、闹钟判据、结果格式化、缓存回退文案）
 *   在 `:core`，本类只剩调用；
 * - **Android 专属那几档**（系统闹钟、应用设置读写）收进 `:feature:agent` 的 [AgentHost] 槽位，
 *   本类不知道它们怎么实现；
 * - **取数**（下面那二十来个 `*Api`，都已经是 `:data` 的类）留在本类。
 *
 * 安全约束：
 * - 不碰学校系统的写/预订/支付接口；写的只有本机：记偏好、改 App 设置、加日程/待办、设闹钟
 * - 优先复用 SessionManager 已有站点会话；若对应子系统未登录，调用一次 ensureSite，
 *   60s 内不重试（防止反复触发导致服务端风控）
 * - Auth 异常直接上抛给 AgentRunner 终止循环（不重试）
 * - 优先命中 DataCache，减少对学校服务器的请求
 *
 * 唯一一处例外是 `add_schedule_event`（自建日程写入）：它的本体仍在本类（Room 写入 + 与
 * 课程/已有日程的冲突判定是一次不可分的动作，见 [AgentCapability.SCHEDULE_EVENT_WRITE]），
 * 但它画不画由宿主声明的能力决定 —— 没声明这一档的端一个字都不画、调了也回 not_found。
 */
class AgentToolRegistry(
    private val env: AgentToolEnv,
    /** 记住的用户偏好（[AgentMemory]）：宿主可以换一份落盘实现，见那个类的 KDoc。 */
    memory: AgentMemory = AgentMemory(),
    /** 端上的能力槽位（见 `:feature:agent` 的 [AgentHost]）：闹钟、应用设置那几档由它接。 */
    private val host: AgentHost,
    override val allowInteractiveLogin: Boolean = false,
    /** 教师检索（公开站点）；测试可换成夹具。 */
    faculty: com.xjtu.toolbox.faculty.FacultyApi = com.xjtu.toolbox.faculty.FacultyApi(),
    /** DeepSeek Key（同联网搜索），给扫描页和老式 doc/ppt 做 OCR；空串则只在本机读。 */
    private val ocrKey: String = "",
    demo: DemoScheduleHost? = null,
) : CampusAgentTools(memory, faculty, demo) {
    override val sessionManager get() = env.sessionManager
    override val dataCache: ScheduleCacheStore get() = env.cache
    override val customCourses get() = env.customCourses
    override val calendar = com.xjtu.toolbox.calendar.SchoolCalendarApi()
    override val emptyRoomStore get() = env.emptyRoomStore
    override suspend fun here() = if (demo != null) null else env.locate()
    override fun profileCampus() = env.profileCampus()

    private val lmsOwner = com.xjtu.toolbox.account.AccountContext.activeAccountId.orEmpty()
    private val sessionCurrent = host.captureSession()

    override suspend fun lmsLinks(): ScheduleAgentQueries.LmsLinks? =
        if (demo != null) null else cachedScheduleLmsLinks(dataCache, lmsOwner, sessionCurrent)

    override fun yellowPage() = env.yellowPage()
    override fun emptyRoomSourcePref(): String? =
        com.xjtu.toolbox.platform.keyValueStore(if (demo != null) "empty_room_demo" else "empty_room").getString("empty_room_source")

    // [AgentTools] 是 `:core` 调度循环（[AgentRunner]）要的三件事：工具清单 / 限流分组键 / 执行一次调用。
    // `memoryBlock()` 不在其中：它是系统提示那一侧要的，调用方是 ViewModel。

    /**
     * 限流分组键：同一个后端系统的两次调用之间要隔开一点，别连着猛打学校服务器。
     * 返回 null 表示纯本地工具（算术、设闹钟、记偏好等），不需要间隔。
     */
    override fun rateLimitKeyOf(toolName: String): String? = agentToolSite(toolName)

    /** 只读取数、卡片经 emitWidget 记的这些可以同一轮并行（不同站点同时跑，同一站点仍串行）。 */
    override fun runsInParallel(toolName: String): Boolean = toolName in parallelReads

    /**
     * 交回外部来源内容的工具：通知正文、学辅文件、思源作业说明与附件、活动正文、当前页文字（含内置浏览器网页）、
     * 教师简介。循环给它们的结果加定界，见 [AgentTools.isExternalSource]。
     */
    override fun isExternalSource(toolName: String): Boolean = toolName in externalSources

    private val externalSources = setOf(
        "get_notifications", "list_zyxf", "read_zyxf_file", "get_lms", "get_lms_activity", "activity",
        "read_current_page", "find_faculty",
    )

    /** 持久写入每次都要用户点头：偏好会进之后每段对话的系统提示，应用设置改了一直生效。 */
    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrNull() ?: return null
        return when (toolName) {
            "preference" -> {
                if (args.argStr("action")?.trim() == "list") return null
                val key = args.argStr("key").orEmpty().trim()
                val value = args.argStr("value").orEmpty().trim()
                if (key.isEmpty()) null
                else if (value.isEmpty()) ToolApproval("允许小岱忘掉这条偏好？", "忘掉：$key", ToolApproval.Kind.PERSISTENT)
                else ToolApproval("允许小岱记住这条偏好？", "$key：$value\n之后每段对话都会带上它。", ToolApproval.Kind.PERSISTENT)
            }
            "app_setting" -> AgentAppSettings.approval(args)
            "get_empty_rooms" -> when (runCatching { AgentSeatAction.of(args) }.getOrNull()) {
                AgentSeatAction.SET -> args.argStr("room")?.trim()?.takeIf { it.isNotEmpty() }?.let { room ->
                    val old = StudySeatStore.current(seatAccount)?.room?.takeIf { it != room }
                    ToolApproval("允许小岱记下你坐在这间？", room + old?.let { "\n会替换现在的 $it。" }.orEmpty(), ToolApproval.Kind.LOCAL)
                }
                AgentSeatAction.CLEAR -> StudySeatStore.current(seatAccount)?.let {
                    ToolApproval("允许小岱取消「我坐这儿」？", it.room, ToolApproval.Kind.LOCAL)
                }
                null -> null
            }
            else -> null
        }
    }

    private val parallelReads = setOf(
        "get_calendar", "get_schedule", "get_exam_schedule", "search_school_courses", "get_empty_rooms",
        "get_attendance", "get_grades", "get_card_info", "get_notifications", "search_yellow_page",
        "find_faculty", "get_library", "list_zyxf", "read_zyxf_file", "get_textbooks", "get_coupons",
        "get_lms", "get_lms_activity", "get_fitness_score", "calculate", "app_guide", "search_campus_guide",
        "read_current_page",
    )




    /** 一网通办拉到的身份。姓名、学院都是死数据，记下来免得为它反复联网。 */
    @kotlinx.serialization.Serializable
    private data class YwtbIdentity(val name: String = "", val college: String = "")

    /** 见 [YwtbIdentity]。缓存目录本身按账号隔离，键不必再带账号。 */
    private val YWTB_IDENTITY_KEY = "agent_ywtb_identity"

    /**
     * 组装用户画像，注入首条 system prompt：姓名、学号（解析入学年/年级·学期、生源地）、学院。
     * 姓名/学院优先读缓存（昵称、校园卡），缺失则在线拉一网通办个人信息并缓存。
     *
     * **不缓存拼好的结果。** 这段话是从昵称、校园卡、学籍档案几处**本地**存储拼出来的，
     * 重算一次只是几个磁盘读。缓存成品反而要在每个上游变化点手动失效，而以前一处都没有：
     * 先用屁岱、后进「我的」页把学籍档案补上，画像里就一直缺校区、专业、班级，
     * 要等 TTL 到期才换——期间屁岱会拿兴庆的教室回答创新港的学生，正是校区字段要防的事。
     * 现在每次重算，档案补上、登录完成都当场反映到下一句。
     *
     * @param allowNetwork 本地补不齐姓名/学院时，是否允许联网拉一网通办。没登录时每轮都去
     *   撞一次网络只会白等，所以由调用方控制节奏（见 AgentViewModel）。
     */
    override suspend fun userContext(allowNetwork: Boolean): String = withContext(Dispatchers.IO) {
        if (demo != null) return@withContext demo.student.profileLines().joinToString("\n")
        val sid = env.activeUsername
        val (name, college) = nameAndCollege(allowNetwork)

        val lines = mutableListOf<String>()
        name?.let { lines.add("- 姓名：$it") }
        // 登录名是手机号时不当学号写进画像，也不从里面推年级和生源地
        val enrolled = com.xjtu.toolbox.account.ProvinceCode.enrollYear(sid, com.xjtu.toolbox.util.todayOnCampus().year)
        if (sid.isNotBlank() && !(sid.length == 11 && sid.startsWith("1"))) {
            lines.add(studentIdLine(sid, enrolled))
            if (enrolled != null) com.xjtu.toolbox.account.ProvinceCode.of(sid)?.let { lines.add("- 生源地：${it}省（学号省码${sid.substring(3, 5)}）") }
        }
        college?.let { lines.add("- 学院：$it") }

        // 学籍档案（hello.xjtu.edu.cn，本地缓存，不联网）。
        // **刻意不做成工具**：这些字段静态、在"我的"页面就摆着，让模型专门调一次工具去查
        // 纯属绕远。它们的价值在于当**上下文**——比如推荐空教室时默认按校区过滤，
        // 而不是把创新港的教室报给兴庆的用户。
        lines += runCatching { env.profileLines(collegeKnown = !college.isNullOrBlank()) }.getOrDefault(emptyList())

        if (lines.isEmpty()) return@withContext ""
        lines.joinToString("\n")
    }

    /** 姓名与学院：昵称、校园卡、记下的一网通办身份依次补，还缺且 [allowNetwork] 才联网拉一网通办。 */
    private suspend fun nameAndCollege(allowNetwork: Boolean): Pair<String?, String?> {
        var name = runCatching { env.nickname() }
            .getOrNull()?.takeIf { it.isNotBlank() }
        var college: String? = null
        runCatching { env.cardInfo() }.getOrNull()?.let { ci ->
            if (name.isNullOrBlank()) name = ci.name.takeIf { it.isNotBlank() }
            college = ci.department.takeIf { it.isNotBlank() }
        }
        // 一网通办那一趟是这里唯一的网络开销，所以单独把结果记下来：姓名和学院是死数据，
        // 记住了就不必再为它联网。缓存目录本身按账号隔离，不会串到别的账号。
        if (name.isNullOrBlank() || college.isNullOrBlank()) {
            dataCache.readAs<YwtbIdentity>(YWTB_IDENTITY_KEY, ScheduleCache.TERM_TTL_MS)?.let { id ->
                if (name.isNullOrBlank()) name = id.name.takeIf { it.isNotBlank() }
                if (college.isNullOrBlank()) college = id.college.takeIf { it.isNotBlank() }
            }
        }
        if (allowNetwork && (name.isNullOrBlank() || college.isNullOrBlank())) {
            ensureSite(LoginType.YWTB)?.let { ywtbSite ->
                runCatching { env.ywtbIdentity(ywtbSite) }.getOrNull()?.let { (userName, organization) ->
                    if (name.isNullOrBlank()) name = userName.takeIf { it.isNotBlank() }
                    if (college.isNullOrBlank()) college = organization.takeIf { it.isNotBlank() }
                    val fetchedName = name.orEmpty()
                    val fetchedCollege = college.orEmpty()
                    if (fetchedName.isNotBlank() || fetchedCollege.isNotBlank()) {
                        runCatching { dataCache.writeAs(YWTB_IDENTITY_KEY, YwtbIdentity(fetchedName, fetchedCollege)) }
                    }
                }
            }
        }

        return name to college
    }

    /** 学号一行：入学年，以及按课表缓存的当前学期算好的年级与学期。 */
    private fun studentIdLine(sid: String, enrollYear: Int?): String = buildString {
        append("- 学号：$sid")
        enrollYear?.let { append("（${it} 级，$it 年秋入学）") }
        // 年级和学期直接算好写出来，不让模型从入学年自己推（跨年、春季学期最容易推错）。
        // 以课表缓存里的当前学期代码为准，如 2025-2026-2 → 学年起始 2025、第 2 学期
        val y = enrollYear
        val term = cachedTermCode()?.split("-")
        val termStart = term?.getOrNull(0)?.toIntOrNull()
        val termNo = term?.getOrNull(2)?.toIntOrNull()
        if (y != null && termStart != null && termNo != null && termStart >= y) {
            val grade = termStart - y + 1
            val postgrad = runCatching {
                env.accountType == AccountType.POSTGRADUATE
            }.getOrDefault(false)
            val names = if (postgrad) listOf("研一", "研二", "研三") else listOf("大一", "大二", "大三", "大四", "大五")
            val gradeName = names.getOrElse(grade - 1) { "入学第 $grade 年" }
            val half = when (termNo) { 1 -> "上"; 2 -> "下"; else -> "小学期" }
            append("；当前 $gradeName$half（${term.joinToString("-")} 学期）")
        }
    }

    // OpenAI function calling 格式的工具描述：表本身在 `:core` 的 `AgentToolCatalog`
    // （纯数据 + 纯构造），这里只把端上声明的能力递过去 —— 没列进 `honored` 的档一个字都不画。
    override val toolDefinitions: String = agentToolDefinitions(host.honored, host.appSettingKeys).let { definitions ->
        if (demo == null) definitions else JsonArray(AppJson.parseToJsonElement(definitions).jsonArray.filter {
            demoAllows(((it.jsonObject["function"] as? JsonObject)?.get("name") as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty())
        }).toString()
    }

    private fun demoAllows(name: String) = name in setOf(
        "get_calendar", "get_schedule", "get_exam_schedule", "search_school_courses", "get_empty_rooms",
        "get_attendance", "get_grades", "get_card_info", "get_notifications", "search_yellow_page", "find_faculty",
        "get_library", "list_zyxf", "read_zyxf_file", "get_textbooks", "get_lms", "get_lms_activity", "preference",
        "open_page", "read_current_page",
    )

    /** 这一档这一端会不会照着办（见 [AgentCapability]）：不在清单里的工具名（纯逻辑与取数）一律放行，[AgentCapability] 里有名字的只有宿主声明了才放过去。 */
    private fun honors(name: String): Boolean =
        AgentCapability.ofTool(name)?.let { it in host.honored } ?: true

    // 端侧保留会话、演示数据源和文件权限。工具名与常用参数只由共享目录解析。
    private val academic by lazy {
        AcademicQueries(
            schedule = { name, args ->
                ScheduleAgentResult(if (name == "get_schedule") getSchedule(args.argStr("date"), args.argStr("term"))
                    else getExamSchedule())
            },
            grades = ::getGrades,
            calendar = ::getCalendar,
            textbooks = { course, term -> ScheduleAgentResult(getTextbooks(course, term)) },
            notices = ::getNotifications,
            rooms = { args ->
                val request = agentRoomRequest(args)
                val seat = AgentSeatAction.of(args)
                ScheduleAgentResult(
                    if (seat != null) {
                        // 工具表里没画这个参数的地方（插件、演示）传过来也不写：那边没有确认弹窗
                        if (AgentCapability.STUDY_SEAT !in host.honored) ToolReply.failed("study_seat", "not_supported")
                        else writeStudySeat(seat, request.room, args.argStr("campus"))
                    } else if (request.room != null) {
                        roomStayReply(request.room!!, args.argStr("campus"), request.until)
                    } else {
                        getEmptyRooms(
                            campus = args.argStr("campus"), building = args.argStr("building"),
                            section = args.argInt("section"), date = args.argStr("date"),
                            view = request.view, sections = request.sections, minimum = request.minimum, from = args.argStr("from"),
                            until = request.until,
                        )
                    },
                )
            },
            yellowPage = ::searchYellowPage,
            schoolCourses = ::searchSchoolCourses,
            attendance = ::getAttendance,
            fitness = ::getFitnessScore,
            coupons = ::getCoupons,
            library = { args -> ScheduleAgentResult(getLibraryBooking() + "\n\n" +
                getLibrarySeats(args.argStr("campus"), args.argStr("area"))) },
            card = ::getCardInfo,
            materials = ::listZyxf,
            faculty = ::findFaculty,
            advisor = { env.advisorContacts().takeIf { it.isNotEmpty() }?.joinToString("\n") ?: ToolReply.empty("advisor_contact") },
            lms = { name, args ->
                val file = args.argStr("file").orEmpty()
                if (name == "get_lms_activity" && file.isNotBlank()) {
                    ScheduleAgentResult(readLmsAttachment(args.lmsRef(), file, docOptions(args)))
                } else readLmsQuery(name, args)
            },
            settings = { args ->
                com.xjtu.toolbox.auth.checkSessionGuard()
                AgentAppSettings.dispatch(args, host::readAppSettings, host::writeAppSetting)
            },
            appGuide = { APP_GUIDE },
        )
    }

    override suspend fun execute(name: String, argsJson: String): String = withContext(Dispatchers.IO) {

        val args = runCatching { AppJson.parseToJsonElement(argsJson).jsonObject }.getOrDefault(JsonObject(emptyMap()))

        // 工具表里没画的那几档直接回 not_found：模型可能凭旧对话里的记忆调过来
        // （那一段历史是在别的端上生成的）。
        if (!honors(name) || (demo != null && !demoAllows(name))) return@withContext ToolReply.notFound("tool", name)

        academic.executeOrNull(name, args)?.let { result ->
            result.widget?.let { pendingWidgets.emitWidget(it) }
            return@withContext result.text
        }
        when (name) {
            "preference" -> memory.handleTool(args)
            "set_alarm" -> host.setAlarm(
                hour = args.argInt("hour"),
                minute = args.argInt("minute"),
                message = args.argStr("message"),
                days = args.argStr("days")
            )
            "add_schedule_event" -> addScheduleEvent(
                title = args.argStr("title"),
                date = args.argStr("date"),
                start = args.argStr("start"),
                end = args.argStr("end"),
                location = args.argStr("location"),
                note = args.argStr("note"),
                weeks = args.argStr("weeks"),
                force = args.argBool("force") ?: false,
            )
            "read_zyxf_file" -> readZyxfFile(args.argInt("file_id") ?: 0, docOptions(args))
            "save_file" -> saveFile(args.argStr("source"), args.argInt("file_id"), args.lmsRef(), args.argStr("file"))
            "activity" -> ssActivity(args.argStr("action"), args.argStr("keyword"), args.argStr("id"), args.argStr("order"),
                confirmed = args.argBool(USER_CONFIRMED_ARG) == true)
            "open_page" -> openPage(args.argStr("page"))
            "read_current_page" -> com.xjtu.toolbox.ui.components.PidaiPageContext.describe()?.let { (title, body) ->
                val shot = com.xjtu.toolbox.ui.components.PidaiPageContext.screenshot
                val sent = shot?.takeIf { args.argBool("screenshot") == true }?.let(host::imageDataUri)?.also { pendingImages.emitImage(listOf(it)) }
                "page: $title\n$body\nscreenshot: " + when {
                    sent != null -> "attached"
                    shot != null -> "available"
                    else -> "none"
                }
            } ?: ToolReply.empty("current_page")
            else -> ToolReply.notFound("tool", name)
        }
    }

    // ── 实现 ──────────────────────────────────────────────────────────────

    /** 跳页只在用户正对着聊天时做；后台任务、自动卡片走的是非交互那份工具表。 */
    private suspend fun openPage(page: String?): String {
        if (!allowInteractiveLogin) return ToolReply.failed("open_page", "not_in_chat")
        return agentOpenPage(page, env::canOpen) { AgentNavigator.open(it) }
    }

    private suspend fun searchSchoolCourses(args: JsonObject): String {
        val epoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
        return SchoolCourseAgentQuery.search(
            args,
            open = { demo?.student?.schoolCourses ?: ensureSite(LoginType.JWXT)?.let { AppSchoolCourseSource(it) } },
            isCurrent = { epoch == com.xjtu.toolbox.account.AccountContext.switchEpoch },
            unavailable = { loginHint(LoginType.JWXT) },
            failure = { ToolReply.failed("search_school_courses", it.message) },
        )
    }

    /** 系统日历里 [from] 起 [days] 天的日程，一条一行；用户没允许或没有时空串。 */
    override suspend fun systemCalendarNote(from: LocalDate, days: Int, termCode: String, startDate: LocalDate): String {
        val (begin, end) = com.xjtu.toolbox.schedule.SystemCalendarRules.queryWindow(from.toKx(), days)
        val all = runCatching { env.systemCalendar(begin, end) }.getOrDefault(emptyList())
        if (all.isEmpty()) return ""
        val saved = runCatching {
            env.customCourses.getByTerm(com.xjtu.toolbox.account.AccountContext.activeAccountId ?: "", termCode)
        }.getOrDefault(emptyList())
        return com.xjtu.toolbox.agent.systemCalendarNote(from.toKx(), days, startDate.toKx(), all, saved)
    }

    private suspend fun getAttendance(limit: Int): ScheduleAgentResult {
        return try {
            val api = demo?.student?.attendance ?: com.xjtu.toolbox.attendance.AppAttendanceSource(
                ensureSite(LoginType.ATTENDANCE) ?: return ScheduleAgentResult(loginHint(LoginType.ATTENDANCE)),
            )
            AttendanceAgentQuery.query(api, dataCache, limit)
        } catch (e: Exception) {
            e.checkAgentSessionFailure()
            ScheduleAgentResult(agentStaleFallback(dataCache, "agent_attendance", ToolReply.failed("get_attendance", null)))
        }
    }

    private suspend fun getGrades(term: String?): AgentGradesResult {
        return try {
            val all = if (demo != null) demo.student.gradeReport() else {
                val site = ensureSite(LoginType.JWXT) ?: return AgentGradesResult(loginHint(LoginType.JWXT))
                val studentId = env.activeUsername
                if (studentId.isBlank()) return AgentGradesResult(ToolReply.failed("lookup", "no_student_id"))
                ScoreReportApi(site).getReportedGrade(studentId)
            }
            val result = agentGrades(all, term)
            if (result.widget == null) return result
            dataCache.writeJson("agent_grades_${term ?: "all"}", result.text)
            result
        } catch (e: Exception) {
            e.checkAgentSessionFailure()
            AgentGradesResult(agentStaleFallback(dataCache, "agent_grades_${term ?: "all"}", ToolReply.failed("get_grades", e.message)))
        }
    }

    private suspend fun getCardInfo(days: Int?, detail: Boolean = false): ScheduleAgentResult {
        val source = demo?.student?.campusCard ?: AppCampusCardSource(
            ensureSite(LoginType.CAMPUS_CARD) ?: return ScheduleAgentResult(loginHint(LoginType.CAMPUS_CARD)), env.cardStore,
        )
        val result = CardAgentQuery.query(source, dataCache, days, detail)
        return result
    }

    /**
     * 没点名来源时，按身份挑这个人真正会看的几个站，而不是固定一组：
     * - 本科生：教务处、学生处、实践教学中心，加所在书院；
     * - 研究生：研究生院（教务处、学生处、书院的通知基本与研究生无关）；
     * - 都加 OA 通知和所在学院。
     * 学院 / 书院从本地缓存里取（校园卡、一网通办、学籍档案），不为此联网；取不到就只用校级几个。
     */
    private fun identityNoticeSources(): List<com.xjtu.toolbox.notification.NotificationSource> {
        val postgrad = runCatching {
            env.accountType == AccountType.POSTGRADUATE
        }.getOrDefault(false)
        val (profileDept, profileAcademy) = runCatching { env.profileOrgs() }.getOrDefault(null to null)
        val departments = listOfNotNull(
            profileDept,
            runCatching { env.cardInfo()?.department }.getOrNull(),
            dataCache.readAs<YwtbIdentity>(YWTB_IDENTITY_KEY, ScheduleCache.TERM_TTL_MS)?.college,
        )
        return AgentNoticeQueries.sources(postgrad, departments, profileAcademy)
    }

    private suspend fun getNotifications(args: JsonObject): ScheduleAgentResult {
        val api = com.xjtu.toolbox.notification.NotificationApi()
        val result = AgentNoticeQueries(
            dataCache, ::identityNoticeSources,
            latest = { sites, deadline -> api.getMergedNotificationsWithSkipped(sites, 1, deadlineMs = deadline) },
            search = { sites, keyword -> api.search(sites, keyword) },
        ).query(args)
        return result
    }

    private suspend fun getLibraryBooking(): String {
        demo?.library?.let { library ->
            val booking = library.bookingInfo()
            val reservation = booking?.let { "当前预约：${it.area}，座位 ${it.seatId}" } ?: "当前没有预约"
            return reservation
        }
        val site = ensureSite(LoginType.LIBRARY)
            ?: return loginHint(LoginType.LIBRARY)
        return try {
            LibraryAgentQuery.bookingText(com.xjtu.toolbox.library.LibraryApi(com.xjtu.toolbox.library.AppLibrarySession(site)).getMyBooking())
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("get_library.booking", e.message)
        }
    }

    // ── 仲英学辅资料站（公开查询，不带校园账号凭据） ──

    private suspend fun listZyxf(args: JsonObject): ScheduleAgentResult = withContext(Dispatchers.IO) {
        val result = ZyxfAgentQuery(
            search = { ZyxfApi.search(it) },
            folder = { id, sort, desc -> ZyxfApi.listFolder(id, sort, desc) },
            breadcrumb = { ZyxfApi.breadcrumb(it) },
        ).query(args, canSave = AgentCapability.FILE_SAVE in host.honored) { ToolReply.failed("list_zyxf", it.message) }
        result
    }

    /** 这一轮工具读到的图（PDF 页面、当前页截图等），调度循环取走后交给模型看。 */
    private val pendingImages = mutableListOf<String>()
    private val documentCache = AgentDocumentCache()

    override fun drainImages(): List<String> = pendingImages.toList().also { pendingImages.clear() }

    private val ocr = ocrKey.takeIf { it.isNotBlank() }?.let { DeepSeekOcr(it) }

    /** 读一份文档：转成文字或页面图（见 [AgentDocReader]），图先攒着等循环来取。 */
    private suspend fun readDoc(name: String, bytes: ByteArray, options: AgentDocReader.Options): String {
        val doc = AgentDocReader.read(env.docBackend, name, bytes, options, ocr)
        pendingImages.emitImage(doc.images)
        return doc.text
    }

    private fun docOptions(args: JsonObject) = AgentDocReader.Options(
        args.argStr("pages"), args.argStr("mode") ?: "auto", args.argInt("text_offset") ?: 0, args.argStr("query"),
    )

    private suspend fun readZyxfFile(fileId: Int, options: AgentDocReader.Options): String = withContext(Dispatchers.IO) {
        if (fileId <= 0) return@withContext ToolReply.missing("file_id")
        try {
            val document = documentCache.getOrLoad("zyxf:$fileId") {
                com.xjtu.toolbox.zyxf.ZyxfApi.readBytes(fileId)?.let { (name, bytes) -> AgentDocumentCache.Document(name, bytes) }
            } ?: return@withContext ToolReply.failed("read_zyxf_file", "download_or_too_large")
            readDoc(document.name, document.bytes, options)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolReply.failed("read_zyxf_file", e.message)
        }
    }

    /** 学辅资料或思源附件存进「下载」，并记进下载管理。 */
    private suspend fun saveFile(source: String?, fileId: Int?, ref: LmsRef, file: String?): String =
        withContext(Dispatchers.IO) {
            when (source) {
                "zyxf" -> {
                    val id = fileId?.takeIf { it > 0 } ?: return@withContext ToolReply.missing("file_id")
                    val saved = runCatching { com.xjtu.toolbox.zyxf.ZyxfApi.download(env.zyxfSaver, id)?.name }.getOrNull()
                    if (saved != null) "ok: saved; file: $saved; where: 我的 → 下载管理" else ToolReply.failed("save_file", "download")
                }
                "lms" -> {
                    val (name, bytes) = when (val r = lmsAttachmentBytes(ref, file)) {
                        is LmsFile.Ok -> r.name to r.bytes
                        is LmsFile.Error -> return@withContext r.reply
                    }
                    val saved = env.saveDownload(name, bytes)
                    if (saved != null) "ok: saved; file: $name; where: 我的 → 下载管理" else ToolReply.failed("save_file", "write")
                }
                else -> ToolReply.badValue("source", "zyxf/lms")
            }
        }

    private suspend fun getLibrarySeats(campusArg: String?, area: String?): String {
        demo?.library?.let { return demoLibrarySeats(it, campusArg, area) }
        val site = ensureSite(LoginType.LIBRARY)
            ?: return loginHint(LoginType.LIBRARY)
        val api = com.xjtu.toolbox.library.LibraryApi(com.xjtu.toolbox.library.AppLibrarySession(site))
        val bookingResult = api.fetchMyBooking()
        val booking = if (bookingResult.isSuccess) LibraryAgentQuery.bookingSummary(bookingResult.getOrNull()) else null
        val home = com.xjtu.toolbox.library.LibraryHomeCampus.forActiveAccount()
        var current = withContext(Dispatchers.IO) { runCatching { api.getCurrentCampus() }.getOrNull() }
        // 上次查别的校区时进程被杀、没切回去：先切回原校区（图书馆页也认这份记录）
        home.pending()?.let { back ->
            if (current == back || withContext(Dispatchers.IO) { runCatching { api.switchCampus(back) }.getOrDefault(false) }) {
                home.remember(null)
                current = back
            }
        }
        val requested = campusArg?.trim()?.takeIf { it.isNotEmpty() }?.let { arg ->
            LibraryAgentQuery.matchCampus(arg)
                ?: return ToolReply.notFound("campus", arg, com.xjtu.toolbox.library.LibraryCampus.entries.map { it.displayName })
        }
        val preferred = if (requested != null) null else preferredCampus()?.let { p ->
            com.xjtu.toolbox.library.LibraryCampus.entries.firstOrNull { p.contains(it.displayName) }
        }
        val campus = requested ?: preferred ?: current ?: com.xjtu.toolbox.library.LibraryCampus.DEFAULT

        // 区域和空座都跟着账号在图书馆系统里的校区（rplace）走：查别的校区得先切过去，查完切回来，
        // 和图书馆页「看一眼别的校区」一个规矩——不能因为屁岱查了一下就把用户的账号留在那边。
        // 切走前先记下原校区：中途被杀，下次（这里或图书馆页）照记录切回
        val away = current != null && campus != current
        if (away) home.remember(current)
        // null = 结果不明（提交那一发出错，学校可能已经切了）：切回记录得留着，下次照记录切回
        val switchOutcome: Boolean? = if (!away) false else withContext(Dispatchers.IO) {
            try {
                api.switchCampus(campus)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        val switched = switchOutcome == true
        if (away && switchOutcome == false) home.remember(null)
        if (current != null && campus != current && !switched) {
            return ToolReply.failed("get_library.campus", "切到${campus.displayName}查询失败")
        }
        try {
            val result = withContext(Dispatchers.IO) {
                LibraryAgentQuery(
                    api::getFloorAreas, { api.cachedAreaStats }, com.xjtu.toolbox.library.LibraryApi.AREA_MAP, api::getSeats,
                ) { code ->
                    val layout = api.getSeatLayout(code)
                    val name = com.xjtu.toolbox.library.LibraryPages.planImageNames(code).getValue(null)
                    env.planImage(name) { api.getPlanImage(it) }?.let { name to layout }
                }.inCampus(campus, area, booking)
            }
            result.widget?.let { pendingWidgets.emitWidget(it) }
            return result.text + (booking?.let { "\n本人预约：$it" } ?: "")
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            return ToolReply.failed("get_library.seats", e.message)
        } finally {
            if (switched) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                if (runCatching { api.switchCampus(current!!) }.getOrDefault(false)) home.remember(null)
            }
        }
    }

    private suspend fun demoLibrarySeats(library: com.xjtu.toolbox.demo.DemoLibrarySource, campusArg: String?, area: String?): String {
        val campuses = com.xjtu.toolbox.library.LibraryCampus.entries
        val campus = if (campusArg.isNullOrBlank()) library.campus() else campuses.firstOrNull {
            campusArg.contains(it.displayName) || it.id == campusArg
        } ?: return ToolReply.notFound("campus", campusArg, campuses.map { it.displayName })
        val areas = campus.floorCodes.flatMap { library.areas(it).keys }.associateWith(library::areaNameOf)
        val stats = library.areaStats()
        if (area.isNullOrBlank()) {
            pendingWidgets.emitWidget(LibraryWidget(
                campusId = campus.id, campusName = campus.displayName, areaName = "图书馆空座",
                display = WidgetDisplay(view = "summary"),
                areas = areas.map { (code, name) -> LibraryAreaRef(code, name, stats[code]?.available, stats[code]?.total) },
            ))
            return areas.entries.joinToString("\n") { (code, name) -> "$name：空闲 ${stats[code]?.label.orEmpty()}" }
        }
        val selected = areas.entries.firstOrNull { (code, name) -> area == code || area in name }
            ?: return ToolReply.notFound("area", area, areas.values)
        val result = library.seats(selected.key) as? com.xjtu.toolbox.library.SeatResult.Success
            ?: return ToolReply.empty("library_seats")
        val free = result.seats.filter { it.available }
        return "${selected.value}：空闲 ${free.size} / ${result.seats.size} 座" +
            free.takeIf { it.isNotEmpty() }.orEmpty().joinToString("、", prefix = if (free.isEmpty()) "" else "\n空闲座位：") { it.seatId }
    }



    private suspend fun getTextbooks(course: String?, term: String?): String {
        val studentId = env.activeUsername
        val epoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
        return TextbookAgentQuery.load(
            course, term, dataCache, studentId,
            source = { demo?.session?.source ?: ensureSite(LoginType.JWXT)?.let { JwxtScheduleApi(it) } },
            isCurrent = { epoch == com.xjtu.toolbox.account.AccountContext.switchEpoch && studentId == env.activeUsername },
            unavailable = { loginHint(LoginType.JWXT) },
            failure = { ToolReply.failed("get_textbooks", it.message) },
        )
    }

    /**
     * 智慧社区活动（#465）：查、看、报、取消、我的报名。报名前自己再核一遍报名时间，不全指望模型。
     * apply / cancel 没有 [confirmed]（只有卡片按钮能带）时只核对条件、出确认卡，不提交。
     */
    private suspend fun ssActivity(action: String?, keyword: String?, id: String?, order: String?, confirmed: Boolean): String {
        val site = ensureSite(LoginType.SS) ?: return loginHint(LoginType.SS)
        val api = com.xjtu.toolbox.ss.SsActivityApi(site)
        return try {
            when (action) {
                "group_proof", "search", "mine", "detail", null ->
                    SsActivityAgentQuery(api).query(action ?: "search", keyword, id, order)
                "apply", "cancel" -> ssActivityOne(api, action, id, confirmed)
                else -> ToolReply.badValue("action", "group_proof, search, detail, apply, cancel, mine")
            }
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            ToolReply.notLoggedIn(LoginType.SS.label)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed(action ?: "activity", e.message)
        }
    }

    /** 单个活动：核对条件后报名 / 取消（没 [confirmed] 只出确认卡）。 */
    private suspend fun ssActivityOne(api: com.xjtu.toolbox.ss.SsActivityApi, action: String, id: String?, confirmed: Boolean): String {
        val hd = id?.trim()?.takeIf { it.isNotEmpty() } ?: return ToolReply.missing("id")
        val d = api.detail(hd)
        suspend fun confirmCard(note: String): String {
            // 记进这次调用自己的格子（循环给每个调用一个），不留在共用缓冲里串到下一轮
            pendingWidgets.emitWidget(ActivityConfirmWidget(hd, action, d.base.title, d.base.start, d.place, note,
                cardId = kotlin.random.Random.nextLong().toULong().toString(36)))
            return ToolReply.CARD_SHOWN + "\ncard_display: activity_confirm; action=$action; user_taps_to_confirm; not_submitted_yet"
        }
        return when (action) {
            "apply" -> {
                d.applyBlocker(com.xjtu.toolbox.util.nowOnCampus())?.let { return ToolReply.failed("apply", it) }
                if (!confirmed) return confirmCard(if (d.needReview) "报名后需审核" else "")
                api.apply(hd)
                "ok: applied; ${d.base.title}${if (d.needReview) "; 需审核，结果看 mine" else ""}"
            }
            "cancel" -> {
                if (!d.applied) return ToolReply.failed("cancel", "还没报名")
                if (!d.canCancel) return ToolReply.failed("cancel", "这个活动不允许取消报名")
                if (!confirmed) return confirmCard("")
                api.cancel(hd)
                "ok: cancelled; ${d.base.title}"
            }
            else -> ToolReply.badValue("action", "apply, cancel")
        }
    }

    private suspend fun getCoupons(status: String? = null): String {
        val site = ensureSite(LoginType.COUPON)
            ?: return loginHint(LoginType.COUPON)
        val api = com.xjtu.toolbox.coupon.CouponApi(site)
        return CouponAgentQuery.read(status, dataCache, api::queryCoupons)
    }

    /** 活动列表每类最多列几条。 */
    private suspend fun lmsSource(): com.xjtu.toolbox.lms.LmsSource? =
        demo?.lms ?: ensureSite(LoginType.LMS)?.let { com.xjtu.toolbox.lms.AppLmsSource(it) }

    private fun lmsQueries(source: com.xjtu.toolbox.lms.LmsSource): LmsAgentQueries {
        val account = com.xjtu.toolbox.account.AccountContext.activeAccountId.orEmpty()
        return LmsAgentQueries(
            source, if (demo == null) dataCache else null,
            storedDues = { if (demo != null) emptyList() else com.xjtu.toolbox.lms.LmsDueStore.load(account) },
            includeLinks = true, plainText = { org.jsoup.Jsoup.parse(it).text() }, errorDetail = { it.message },
        )
    }

    private suspend fun readLmsQuery(name: String, args: JsonObject): ScheduleAgentResult {
        val source = lmsSource() ?: return ScheduleAgentResult(loginHint(LoginType.LMS))
        val result = lmsQueries(source).query(name, args)
        return result
    }

    private sealed interface LmsFile {
        class Ok(val name: String, val bytes: ByteArray) : LmsFile
        class Error(val reply: String) : LmsFile
    }

    /** 找到思源某个活动里的附件并下载字节。 */
    private suspend fun lmsAttachmentBytes(ref: LmsRef, file: String?): LmsFile {
        var failure: String? = null
        val key = listOf(
            "lms", if (demo != null) demoAgentSuffix else com.xjtu.toolbox.account.AccountContext.safeSuffix(),
            ref.courseId?.takeIf { it > 0 }?.let { "id:$it" } ?: "name:" + ref.course.orEmpty().trim(),
            ref.activityId?.takeIf { it != 0 }?.let { "id:$it" } ?: "name:" + ref.activity.orEmpty().trim(),
            file.orEmpty().trim(),
        ).joinToString("\n")
        val document = documentCache.getOrLoad(key) {
            when (val result = loadLmsAttachment(ref, file)) {
                is LmsFile.Ok -> AgentDocumentCache.Document(result.name, result.bytes)
                is LmsFile.Error -> { failure = result.reply; null }
            }
        }
        return document?.let { LmsFile.Ok(it.name, it.bytes) }
            ?: LmsFile.Error(failure ?: ToolReply.failed("get_lms_activity.file", "download"))
    }

    private suspend fun loadLmsAttachment(ref: LmsRef, file: String?): LmsFile {
        val source = lmsSource() ?: return LmsFile.Error(loginHint(LoginType.LMS))
        val c = when (val hit = lmsQueries(source).findLmsCourse(source, ref)) {
            is LmsCourseHit.Ok -> hit.course
            is LmsCourseHit.Error -> return LmsFile.Error(hit.reply)
        }
        val brief = when (val hit = lmsQueries(source).findLmsActivity(source, c, ref)) {
            is LmsActivityHit.Ok -> hit.activity
            is LmsActivityHit.Error -> return LmsFile.Error(hit.reply)
        }
        val detail = if (brief.type == com.xjtu.toolbox.lms.LmsActivityType.EXAM) brief else source.activityDetail(brief.id, brief)
        val uploads = (detail.uploads + detail.submissionList?.list.orEmpty().flatMap { it.uploads }).distinctBy { Triple(it.id, it.name, it.downloadUrl) }
        val key = file?.trim().orEmpty()
        val exact = uploads.filter { it.id.toString() == key || it.name.equals(key, ignoreCase = true) }
        val matches = exact.ifEmpty { uploads.filter { key.isBlank() || it.name.contains(key, ignoreCase = true) } }
        if (matches.size > 1) return LmsFile.Error("result: ambiguous_file; matches: ${matches.joinToString("; ") { "${it.name} (file=${it.id})" }}")
        val upload = matches.singleOrNull() ?: return LmsFile.Error(ToolReply.notFound("file", key, uploads.map { it.name }))
        val bytes = source.uploadBytes(upload) ?: return LmsFile.Error(ToolReply.failed("get_lms_activity.file", "download"))
        return LmsFile.Ok(upload.name, bytes)
    }

    private suspend fun readLmsAttachment(ref: LmsRef, file: String?, options: AgentDocReader.Options): String = try {
        when (val r = lmsAttachmentBytes(ref, file)) {
            is LmsFile.Error -> r.reply
            is LmsFile.Ok ->
                if (AgentDocReader.canRead(r.name)) withContext(Dispatchers.IO) { readDoc(r.name, r.bytes, options) }
                else "result: unsupported_type; file: ${r.name}"
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
        throw e
    } catch (e: Exception) {
        ToolReply.failed("get_lms_activity.file", e.message)
    }

    private suspend fun getFitnessScore(year: String?): String {
        val epoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
        val site = ensureSite(LoginType.FITNESS)
            ?: return loginHint(LoginType.FITNESS)
        return fitnessAgentQuery(
            com.xjtu.toolbox.fitness.FitnessApi(site),
            year,
            isCurrent = { epoch == com.xjtu.toolbox.account.AccountContext.switchEpoch },
            includeIdentity = true,
            failure = { ToolReply.failed("get_fitness_score", it.message) },
        )
    }

    /**
     * 往本 App 的日程里加一条（和日程页「添加日程」同一张表），只加进**当前学期**。
     *
     * 写入前查冲突：正式课表（缓存）和已有的自建日程都算，周次、星期、时间三样都重叠才算撞。
     * 撞了默认不写，把冲突列给模型，由它问过用户再带 force 重试——
     * 日程页手动添加时也是先弹「时间冲突」让人选，这里不能替用户默默决定。
     */
    private suspend fun addScheduleEvent(
        title: String?,
        date: String?,
        start: String?,
        end: String?,
        location: String?,
        note: String?,
        weeks: String?,
        force: Boolean,
    ): String {
        val name = title?.trim()?.takeIf { it.isNotBlank() } ?: return ToolReply.missing("title")
        val day = date?.trim()?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: return ToolReply.badFormat("date", "yyyy-MM-dd")
        val hhmm = DateTimeFormatter.ofPattern("H:mm")
        val startTime = start?.trim()?.let { runCatching { LocalTime.parse(it, hhmm) }.getOrNull() }
            ?: return ToolReply.badFormat("start", "HH:mm")
        val endTime = end?.trim()?.takeIf { it.isNotBlank() }
            ?.let { runCatching { LocalTime.parse(it, hhmm) }.getOrNull() ?: return ToolReply.badFormat("end", "HH:mm") }
            ?: startTime.plusHours(1)
        val startMin = startTime.hour * 60 + startTime.minute
        val endMin = endTime.hour * 60 + endTime.minute
        if (endMin <= startMin) return ToolReply.outOfRange("end", "> start")

        ensureScheduleLoaded(null)?.let { return it }
        val termCode = cachedTermCode() ?: return ToolReply.failed("add_schedule_event", "no_term_code")
        val termStart = cachedStartDate(termCode)
            ?: return ToolReply.failed("add_schedule_event", "no_term_start_date")
        val accountId = com.xjtu.toolbox.account.AccountContext.activeAccountId ?: ""
        val candidate = agentScheduleEventPlan(
            accountId, termCode, termStart.toKx(), day.toKx(), name, startMin, endMin, location, note, weeks,
            summerNow = XjtuTime.isSummerTime(), createdAt = kotlin.time.Clock.System.now().toEpochMilliseconds(),
        )
        val plan = when (candidate) {
            is AgentScheduleEventPlan.Invalid -> return candidate.reply
            is AgentScheduleEventPlan.Ready -> candidate
        }
        val entity = plan.event

        val dao = env.customCourses
        val conflicts = mutableListOf<String>()
        dao.getConflicts(accountId, termCode, entity.dayOfWeek, 1, com.xjtu.toolbox.schedule.MAX_SECTIONS)
            .filter { com.xjtu.toolbox.schedule.CustomCourseConflicts.conflicts(entity.toCourseItem(), it.toCourseItem(), sameTerm = entity.termCode == it.termCode) }
            .forEach { other ->
                val shared = com.xjtu.toolbox.schedule.CustomCourseConflicts.sharedWeeks(entity.weekBits, other.weekBits)
                conflicts += "${other.courseName}（自建，${com.xjtu.toolbox.schedule.CustomCourseConflicts.describeWeeks(shared)}）"
            }
        val official = ScheduleCache.readCourses(dataCache, termCode).orEmpty()
        official.filter(plan::overlapsOfficialTime).forEach { c ->
            val shared = com.xjtu.toolbox.schedule.CustomCourseConflicts.sharedWeeks(entity.weekBits, c.weekBits)
            if (shared.isNotEmpty()) {
                conflicts += "${c.courseName}（课程，${com.xjtu.toolbox.schedule.CustomCourseConflicts.describeWeeks(shared)}）"
            }
        }
        if (conflicts.isNotEmpty() && !force) {
            return "error: conflict; not_added: true; with: ${conflicts.joinToString("；")}; retry_with: force=true"
        }

        return try {
            dao.insert(entity)
            // 日程页经存储的 Flow 自动刷新；小组件之类依赖它的东西由端上刷新
            env.onScheduleEventAdded()
            "ok: added; term: $termCode; title: $name; weekday: ${entity.dayOfWeek}; " +
                "time: ${"%02d:%02d".format(startTime.hour, startTime.minute)}-${"%02d:%02d".format(endTime.hour, endTime.minute)}; " +
                "weeks: ${com.xjtu.toolbox.schedule.CustomCourseConflicts.describeWeeks(plan.weeks)}" +
                if (conflicts.isNotEmpty()) "; overlaps_kept: ${conflicts.joinToString("；")}" else ""
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("add_schedule_event", e.message)
        }
    }
}
