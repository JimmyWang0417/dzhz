package com.xjtu.toolbox.agent

import com.xjtu.toolbox.data.l10n.DataStrings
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

import com.xjtu.toolbox.card.allTransactions
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.emptyroom.StudySeatStore
import com.xjtu.toolbox.schedule.AppSchoolCourseSource
import com.xjtu.toolbox.schedule.SCHOOL_COURSE_CAMPUSES
import com.xjtu.toolbox.schedule.SCHOOL_COURSE_ELECTIVE_CATEGORIES
import com.xjtu.toolbox.schedule.SchoolCourseQuery
import com.xjtu.toolbox.util.toKx
import com.xjtu.toolbox.lms.agentLabel
import com.xjtu.toolbox.lms.agentTimeText
import com.xjtu.toolbox.lms.dueRaw
import com.xjtu.toolbox.lms.lmsAgentTime
import com.xjtu.toolbox.lms.lmsInstant
import com.xjtu.toolbox.zyxf.breadcrumb
import com.xjtu.toolbox.zyxf.download
import com.xjtu.toolbox.zyxf.listFolder
import com.xjtu.toolbox.zyxf.readBytes
import com.xjtu.toolbox.zyxf.search

import com.xjtu.toolbox.fitness.orderedFitnessYears
import com.xjtu.toolbox.fitness.pickFitnessYear
import com.xjtu.toolbox.fitness.yearValue
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.readAs
import com.xjtu.toolbox.schedule.withoutSaved
import com.xjtu.toolbox.schedule.writeAs
import com.xjtu.toolbox.score.ScoreReportApi
import com.xjtu.toolbox.schedule.XjtuTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.util.CampusZoneId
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

    override suspend fun lmsLinks(): LmsLinks? {
        if (demo != null) return null
        val courses = runCatching { com.xjtu.toolbox.lms.StoreLmsCache(dataCache).readCourses() }.getOrNull()
            ?.takeIf { it.isNotEmpty() } ?: return null
        val dues = com.xjtu.toolbox.lms.LmsDueStore.load(com.xjtu.toolbox.account.AccountContext.activeAccountId.orEmpty())
        val now = kotlin.time.Clock.System.now()
        val asOf = dues.maxOfOrNull { it.fetchedAt }?.takeIf { it > 0 }?.let { com.xjtu.toolbox.util.formatOnCampus(it, "yyyy-MM-dd HH:mm") }
        return LmsLinks(asOf, fun(c: com.xjtu.toolbox.schedule.CourseItem): String? {
            if (c.isUserCreated) return null
            val lms = com.xjtu.toolbox.schedule.lmsCourseMatched(courses, c) ?: return null
            val open = dues.filter { it.courseId == lms.id && !it.submitted && lmsInstant(it.deadline)?.let { d -> d > now } ?: true }
                .sortedBy { it.deadline }
            return "思源 id ${lms.id}" + if (open.isEmpty()) "" else "｜待交 ${open.size}，最近 ${lmsAgentTime(open.first().deadline)} 截止" // l10n-ignore
        })
    }
    override fun yellowPage() = env.yellowPage()
    override fun emptyRoomSourcePref(): String? =
        com.xjtu.toolbox.platform.keyValueStore(if (demo != null) "empty_room_demo" else "empty_room").getString("empty_room_source")

    // [AgentTools] 是 `:core` 调度循环（[AgentRunner]）要的三件事：工具清单 / 限流分组键 / 执行一次调用。
    // `memoryBlock()` 不在其中：它是系统提示那一侧要的，调用方是 ViewModel。

    /**
     * 限流分组键：同一个后端系统的两次调用之间要隔开一点，别连着猛打学校服务器。
     * 返回 null 表示纯本地工具（算术、设闹钟、记偏好等），不需要间隔。
     */
    override fun rateLimitKeyOf(toolName: String): String? = toolSites[toolName]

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
        val s = DataStrings.current
        return when (toolName) {
            "preference" -> {
                if (args.argStr("action")?.trim() == "list") return null
                val key = args.argStr("key").orEmpty().trim()
                val value = args.argStr("value").orEmpty().trim()
                if (key.isEmpty()) null
                else if (value.isEmpty()) ToolApproval(s.agentApproveForgetPrefTitle, s.agentApproveForgetPrefDetail(key), ToolApproval.Kind.PERSISTENT)
                else ToolApproval(s.agentApproveRememberPrefTitle, s.agentApproveRememberPrefDetail(key, value), ToolApproval.Kind.PERSISTENT)
            }
            "app_setting" -> {
                val key = args.argStr("key").orEmpty().trim()
                val value = args.argStr("value").orEmpty().trim()
                if (key.isEmpty() || value.isEmpty()) null
                else ToolApproval(s.agentApproveSettingTitle, s.agentApproveSettingDetail(key, value), ToolApproval.Kind.PERSISTENT)
            }
            "get_empty_rooms" -> when (runCatching { AgentSeatAction.of(args) }.getOrNull()) {
                AgentSeatAction.SET -> args.argStr("room")?.trim()?.takeIf { it.isNotEmpty() }?.let { room ->
                    val old = StudySeatStore.current(seatAccount)?.room?.takeIf { it != room }
                    ToolApproval(s.agentApproveSeatSetTitle, room + old?.let { s.agentApproveSeatSetReplace(it) }.orEmpty(), ToolApproval.Kind.LOCAL)
                }
                AgentSeatAction.CLEAR -> StudySeatStore.current(seatAccount)?.let {
                    ToolApproval(s.agentApproveSeatClearTitle, it.room, ToolApproval.Kind.LOCAL)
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

    /** 工具 → 它访问的后端系统。只用于限流分组。 */
    private val toolSites = mapOf(
        "get_schedule" to "schedule",
        "get_exam_schedule" to "schedule",
        "get_calendar" to "schedule",
        "search_school_courses" to "schedule",
        "get_empty_rooms" to "schedule",
        "get_attendance" to "attendance",
        "get_grades" to "grades",
        "get_card_info" to "card",
        "get_notifications" to "notifications",
        "search_yellow_page" to "yellow_page",
        "get_library" to "library",
        "list_zyxf" to "zyxf",
        "read_zyxf_file" to "zyxf",
        "save_file" to "files",
        "get_textbooks" to "textbook",
        "get_coupons" to "coupon",
        "activity" to "ss",
        "get_lms" to "lms",
        "get_lms_activity" to "lms",
        "get_fitness_score" to "fitness",
        "find_faculty" to "faculty",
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
        name?.let { lines.add("- 姓名：$it") } // l10n-ignore
        // 登录名是手机号时不当学号写进画像，也不从里面推年级和生源地
        val enrolled = com.xjtu.toolbox.account.ProvinceCode.enrollYear(sid, com.xjtu.toolbox.util.todayOnCampus().year)
        if (sid.isNotBlank() && !(sid.length == 11 && sid.startsWith("1"))) {
            lines.add(studentIdLine(sid, enrolled))
            if (enrolled != null) com.xjtu.toolbox.account.ProvinceCode.of(sid)?.let { lines.add("- 生源地：${it}省（学号省码${sid.substring(3, 5)}）") } // l10n-ignore
        }
        college?.let { lines.add("- 学院：$it") } // l10n-ignore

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
        append("- 学号：$sid") // l10n-ignore
        enrollYear?.let { append("（${it} 级，$it 年秋入学）") } // l10n-ignore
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
            val names = if (postgrad) listOf("研一", "研二", "研三") else listOf("大一", "大二", "大三", "大四", "大五") // l10n-ignore
            val gradeName = names.getOrElse(grade - 1) { "入学第 $grade 年" } // l10n-ignore
            val half = when (termNo) { 1 -> "上"; 2 -> "下"; else -> "小学期" } // l10n-ignore
            append("；当前 $gradeName$half（${term.joinToString("-")} 学期）") // l10n-ignore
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

    override suspend fun execute(name: String, argsJson: String): String = withContext(Dispatchers.IO) {

        val args = runCatching { AppJson.parseToJsonElement(argsJson).jsonObject }.getOrDefault(JsonObject(emptyMap()))

        // 工具表里没画的那几档直接回 not_found：模型可能凭旧对话里的记忆调过来
        // （那一段历史是在别的端上生成的）。
        if (!honors(name) || (demo != null && !demoAllows(name))) return@withContext ToolReply.notFound("tool", name)

        when (name) {
            // 当前时间、节次、教学周和校历本是同一件事，合成一个工具
            "get_calendar" -> getCurrentTime() + "\n\n" + getSchoolCalendar(args.argStr("term"))
            "get_schedule" -> getSchedule(args.argStr("date"), args.argStr("term"))
            "get_exam_schedule" -> getExamSchedule()
            "search_school_courses" -> searchSchoolCourses(
                courseName = args.argStr("course_name"),
                teacher = args.argStr("teacher"),
                courseCode = args.argStr("course_code"),
                className = args.argStr("class_name"),
                department = args.argStr("department"),
                campus = args.argStr("campus"),
                term = args.argStr("term"),
                weekday = args.argInt("weekday"),
                section = args.argInt("section"),
                startSection = args.argInt("start_section"),
                endSection = args.argInt("end_section"),
                publicElective = args.argBool("public_elective"),
                electiveCategory = args.argStr("elective_category"),
                limit = args.argInt("limit") ?: 10
            )
            "get_empty_rooms" -> com.xjtu.toolbox.agent.agentRoomRequest(args).let { request ->
                val seat = AgentSeatAction.of(args)
                if (seat != null) {
                    // 工具表里没画这个参数的地方（插件、演示）传过来也不写：那边没有确认弹窗
                    if (AgentCapability.STUDY_SEAT !in host.honored) ToolReply.failed("study_seat", "not_supported")
                    else writeStudySeat(seat, request.room, args.argStr("campus"))
                } else if (request.room != null) roomStayReply(request.room!!, args.argStr("campus"), request.until)
                else getEmptyRooms(
                    campus = args.argStr("campus"), building = args.argStr("building"),
                    section = args.argInt("section"), date = args.argStr("date"),
                    view = request.view, sections = request.sections, minimum = request.minimum, from = args.argStr("from"),
                    until = request.until,
                )
            }
            "get_attendance" -> getAttendance(
                limit = args.argInt("limit") ?: 20
            )
            "get_grades" -> getGrades(args.argStr("term"))
            "get_card_info" -> getCardInfo(args.argInt("days"), args.argBool("detail") == true)
            "get_notifications" -> getNotifications(
                args.argStr("source"),
                args.argInt("limit") ?: 10,
                args.argStr("keyword")?.trim()?.takeIf { it.isNotEmpty() },
            )
            "search_yellow_page" -> searchYellowPage(
                query = args.argStr("query"),
                category = args.argStr("category"),
                limit = args.argInt("limit") ?: 10
            )
            "preference" -> memory.handleTool(args)
            "advisor_contact" -> env.advisorContacts().takeIf { it.isNotEmpty() }?.joinToString("\n") ?: ToolReply.empty("advisor_contact")
            "find_faculty" -> findFaculty(
                name = args.argStr("name") ?: "",
                college = args.argStr("college"),
                limit = args.argInt("limit") ?: 3
            )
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
            // 给关键词就检索，不给就按目录浏览
            "list_zyxf" -> {
                val keyword = args.argStr("keyword").orEmpty()
                if (keyword.isNotBlank()) searchZyxf(keyword)
                else browseZyxf(args.argInt("folder_id") ?: 0)
            }
            "read_zyxf_file" -> readZyxfFile(args.argInt("file_id") ?: 0, docOptions(args))
            "save_file" -> saveFile(args.argStr("source"), args.argInt("file_id"), args.lmsRef(), args.argStr("file"))
            // 我的预约和区域空座一次给全
            "get_library" -> getLibraryBooking() + "\n\n" +
                getLibrarySeats(args.argStr("campus"), args.argStr("area"))
            "get_textbooks" -> getTextbooks(args.argStr("course"), args.argStr("term"))
            "get_coupons" -> getCoupons(args.argStr("status"))
            "activity" -> ssActivity(args.argStr("action"), args.argStr("keyword"), args.argStr("id"), args.argStr("order"),
                confirmed = args.argBool(USER_CONFIRMED_ARG) == true)
            "get_lms" -> {
                val ref = args.lmsRef()
                when {
                    args.argStr("scope") == "assignments" -> getLmsAssignments()
                    ref.course.isNullOrBlank() && (ref.courseId ?: 0) <= 0 -> getLmsCourses()
                    else -> getLmsActivities(ref)
                }
            }
            "get_lms_activity" -> {
                val file = args.argStr("file").orEmpty()
                if (file.isNotBlank()) readLmsAttachment(args.lmsRef(), file, docOptions(args))
                else getLmsActivityDetail(args.lmsRef())
            }
            "get_fitness_score" -> getFitnessScore(args.argStr("year"))
            // 给了 key 和 value 是改，否则列出全部设置
            "app_setting" -> {
                val key = args.argStr("key").orEmpty()
                val value = args.argStr("value").orEmpty()
                if (key.isBlank() || value.isBlank()) host.readAppSettings() else host.writeAppSetting(key, value)
            }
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
            "calculate" -> agentCalculate(args.argStr("expression") ?: "")
            "app_guide" -> APP_GUIDE
            "search_campus_guide" -> campusGuideText(args.argStr("query"), args.argStr("section"), args.argInt("limit"))
            else -> ToolReply.notFound("tool", name)
        }
    }

    // ── 实现 ──────────────────────────────────────────────────────────────

    /** 跳页只在用户正对着聊天时做；后台任务、自动卡片走的是非交互那份工具表。 */
    private suspend fun openPage(page: String?): String {
        if (!allowInteractiveLogin) return ToolReply.failed("open_page", "not_in_chat")
        if (page.isNullOrBlank()) return ToolReply.missing("page")
        val target = agentFindPage(page)?.takeIf { env.canOpen(it.route) }
            ?: return ToolReply.notFound("page", page, agentOpenablePages.filter { env.canOpen(it.route) }.map { it.title })
        return if (AgentNavigator.open(target.route)) "ok: opened; page: ${target.title}" else ToolReply.failed("open_page", "chat_not_visible")
    }

    private suspend fun searchSchoolCourses(
        courseName: String?,
        teacher: String?,
        courseCode: String?,
        className: String?,
        department: String?,
        campus: String?,
        term: String?,
        weekday: Int?,
        section: Int?,
        startSection: Int?,
        endSection: Int?,
        publicElective: Boolean?,
        electiveCategory: String?,
        limit: Int
    ): String {
        val hasFilter = listOf(courseName, teacher, courseCode, className, department, campus, term, electiveCategory)
            .any { !it.isNullOrBlank() } || weekday != null || section != null ||
            startSection != null || endSection != null || publicElective != null
        if (!hasFilter) return ToolReply.missing("any_filter")
        if (weekday != null && weekday !in 1..7) return ToolReply.outOfRange("weekday", "1-7")
        if (section != null && section !in 1..11) return ToolReply.outOfRange("section", "1-11")
        if (startSection != null && startSection !in 1..11) return ToolReply.outOfRange("start_section", "1-11")
        if (endSection != null && endSection !in 1..11) return ToolReply.outOfRange("end_section", "1-11")
        return try {
            val source = demo?.student?.schoolCourses ?: AppSchoolCourseSource(
                ensureSite(LoginType.JWXT) ?: return loginHint(LoginType.JWXT),
            )
            val termCode = term?.takeIf { it.isNotBlank() } ?: source.currentTerm()
            if (termCode.isBlank()) return ToolReply.missing("term")
            val departmentCode = department?.takeIf { it.isNotBlank() }?.let { name ->
                source.departments().firstOrNull {
                    namesMatch(it.name, name)
                }?.code ?: return ToolReply.notFound("department", name)
            }
            val campusCode = campus?.takeIf { it.isNotBlank() }?.let { name ->
                SCHOOL_COURSE_CAMPUSES.firstOrNull {
                    namesMatch(it.name, name)
                }?.code ?: return ToolReply.notFound("campus", name, SCHOOL_COURSE_CAMPUSES.map { it.name })
            }
            val electiveCategoryCode = electiveCategory?.takeIf { it.isNotBlank() }?.let { name ->
                SCHOOL_COURSE_ELECTIVE_CATEGORIES.firstOrNull {
                    namesMatch(it.name, name)
                }?.code ?: return ToolReply.notFound("elective_category", name, SCHOOL_COURSE_ELECTIVE_CATEGORIES.map { it.name })
            }
            val result = source.query(
                SchoolCourseQuery(
                    termCode = termCode,
                    courseName = courseName.orEmpty(),
                    courseCode = courseCode.orEmpty(),
                    teacher = teacher.orEmpty(),
                    departmentCode = departmentCode.orEmpty(),
                    className = className.orEmpty(),
                    campusCode = campusCode.orEmpty(),
                    isPublicElective = publicElective,
                    electiveCategoryCode = electiveCategoryCode.orEmpty(),
                    weekday = weekday ?: 0,
                    startSection = startSection ?: section ?: 0,
                    endSection = endSection ?: section ?: 0,
                ),
                page = 1,
                pageSize = limit.coerceIn(1, 20),
            )
            if (result.courses.isEmpty()) return ToolReply.empty("school_courses")
            buildString {
                append("全校课程查询：共找到${result.totalSize}条，展示${result.courses.size}条：\n") // l10n-ignore
                result.courses.forEach { appendSchoolCourse(it) }
                if (result.totalSize > result.courses.size) append("shown: ${result.courses.size}/${result.totalSize}")
            }.trimEnd()
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("search_school_courses", e.message)
        }
    }

    /** 模型给的名称和列表里的名称互相包含就算对上。 */
    private fun namesMatch(listed: String, name: String) = listed == name || listed.contains(name) || name.contains(listed)

    private fun StringBuilder.appendSchoolCourse(course: com.xjtu.toolbox.schedule.SchoolCourse) {
        append("• ${course.courseName}（${course.courseCode}-${course.sectionNumber}）")
        if (course.teacher.isNotBlank()) append(" / ${course.teacher}")
        append("\n")
        append("  ${course.credit}学分") // l10n-ignore
        if (course.className.isNotBlank()) append(" · 班级:${course.className}") // l10n-ignore
        if (course.department.isNotBlank()) append(" · ${course.department}")
        if (course.campus.isNotBlank()) append(" · ${course.campus}")
        if (course.scheduleLocation.isNotBlank()) append("\n  ${course.scheduleLocation}")
        // 人数类字段可空（campus-api 不投影它们），只在有值时输出。
        val capacity = course.capacity
        val enrolled = course.enrollCount
        val remaining = course.remaining
        if (capacity != null && enrolled != null && remaining != null && capacity > 0) {
            append("\n  已选${enrolled}/${capacity}，剩余${remaining.coerceAtLeast(0)}") // l10n-ignore
        }
        append("\n")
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

    private suspend fun getAttendance(limit: Int): String {
        return try {
            val api = demo?.student?.attendance ?: com.xjtu.toolbox.attendance.AppAttendanceSource(
                ensureSite(LoginType.ATTENDANCE) ?: return loginHint(LoginType.ATTENDANCE),
            )
            val termBh = runCatching { api.getTermBh() }.getOrNull()
            val termStartDate = termBh?.let {
                runCatching { api.getTermList().firstOrNull { t -> t.bh == it }?.startDate }.getOrNull()
            }
            val all = api.getWaterRecords(
                termBh = termBh,
                startDate = termStartDate ?: ""
            )
            val records = all.take(limit.coerceIn(1, 200))
            if (records.isEmpty()) return ToolReply.empty("attendance")
            pendingWidgets.emitWidget(AttendanceWidget(records))
            val text = attendanceText(all, records)
            dataCache.writeJson("agent_attendance", text)
            text
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            agentStaleFallback(dataCache, "agent_attendance", ToolReply.failed("get_attendance", e.message))
        }
    }

    /** 统计按本学期全部记录算（不受 limit 影响），「这学期迟到几次」「高数缺了几次」直接看这里；再列最近几条。 */
    private fun attendanceText(
        all: List<com.xjtu.toolbox.attendance.AttendanceWaterRecord>,
        records: List<com.xjtu.toolbox.attendance.AttendanceWaterRecord>,
    ): String = buildString {
        fun counts(list: List<com.xjtu.toolbox.attendance.AttendanceWaterRecord>) =
            list.groupingBy { it.status.displayName }.eachCount().entries.sortedByDescending { it.value }
                .joinToString("，") { "${it.key} ${it.value}" }
        append("本学期 ${all.size} 条｜${counts(all)}\n") // l10n-ignore
        append("按课程：\n") // l10n-ignore
        all.groupBy { it.courseName }.entries.sortedByDescending { it.value.size }.forEach { (course, list) ->
            append("• $course｜${counts(list)}\n")
        }
        append("最近 ${records.size} 条" + (if (all.size > records.size) "（shown: ${records.size}/${all.size}）" else "") + "：\n") // l10n-ignore
        records.forEach { r ->
            append("${r.courseName}｜${r.date} ${r.startTime}–${r.endTime}节｜${r.status.displayName}") // l10n-ignore
            if (r.location.isNotBlank()) append("｜${r.location}")
            append("\n")
        }
    }

    private suspend fun getGrades(term: String?): String {
        return try {
            val all = if (demo != null) demo.student.gradeReport() else {
                val site = ensureSite(LoginType.JWXT) ?: return loginHint(LoginType.JWXT)
                val studentId = env.activeUsername
                if (studentId.isBlank()) return ToolReply.failed("lookup", "no_student_id")
                ScoreReportApi(site).getReportedGrade(studentId)
            }
            val terms = all.map { it.term }.filter { it.isNotBlank() }.distinct().sortedDescending()
            val grades = if (term != null) all.filter { it.term == term }.ifEmpty { all.filter { term in it.term } } else all
            if (grades.isEmpty()) {
                return if (term != null) ToolReply.notFound("term", term, terms) else ToolReply.empty("grades")
            }

            // 加权平均绩点：按学分加权，仅统计有绩点的课程。
            val contributions = grades.map { g ->
                com.xjtu.toolbox.score.ScoreCalculator.calculateOneCourseContribution(
                    rawScore = g.score,
                    credit = g.coursePoint,
                    reportedGpa = g.gpa,
                )
            }
            val (weightedGpaSum, totalPoints) = com.xjtu.toolbox.score.ScoreCalculator.accumulate(contributions.asSequence())
            val gpa = if (totalPoints > 0) weightedGpaSum / totalPoints else null
            // 加权均分只算数值成绩；等级制、通过/不通过算不进去，数出来告诉模型，免得它以为漏了课
            val numeric = grades.mapNotNull { g -> g.score.trim().toDoubleOrNull()?.let { it to g.coursePoint } }
                .filter { it.second > 0 }
            val numericCredit = numeric.sumOf { it.second }
            val weightedAvg = if (numericCredit > 0) numeric.sumOf { it.first * it.second } / numericCredit else null
            val notInGpa = contributions.count { it.credit <= 0.0 }

            pendingWidgets.emitWidget(GradeWidget(grades, gpa, totalPoints))
            val text = buildString {
                // 统计先算好放第一行（仿问舟的做法），模型不用自己心算
                append("${grades.size} 门｜总学分 %.1f".format(grades.sumOf { it.coursePoint })) // l10n-ignore
                gpa?.let { append("｜加权 GPA %.3f".format(it)) } // l10n-ignore
                weightedAvg?.let { append("｜加权均分 %.2f（仅数值成绩）".format(it)) } // l10n-ignore
                if (notInGpa > 0) append("｜不计入 GPA $notInGpa 门") // l10n-ignore
                append("\n")
                // 不截断：用户可能要求排除某些课程重算 GPA，需要完整成绩列表
                appendGrades(grades, grouped = term == null || grades.map { it.term }.distinct().size > 1)
            }
            dataCache.writeJson("agent_grades_${term ?: "all"}", text)
            text
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            agentStaleFallback(dataCache, "agent_grades_${term ?: "all"}", ToolReply.failed("get_grades", e.message))
        }
    }

    /** 成绩明细；[grouped] 时按学期分段，新学期在前。 */
    private fun StringBuilder.appendGrades(grades: List<com.xjtu.toolbox.score.ReportedGrade>, grouped: Boolean) {
        grades.groupBy { it.term }.toSortedMap(compareByDescending { it }).forEach { (t, list) ->
            if (grouped) append("【${t.ifBlank { "学期不明" }}｜${list.size} 门】\n") // l10n-ignore
            list.forEach { g ->
                append("${g.courseName}｜${g.score}｜${g.coursePoint} 学分") // l10n-ignore
                g.gpa?.let { append("｜绩点 %.2f".format(it)) } // l10n-ignore
                append("\n")
            }
        }
    }

    /** 流水：超过 [CARD_DETAIL_ROWS] 笔且没要全部明细时，先按商户、按天（超过一个月按月）汇总，明细只列最近的。 */
    private fun StringBuilder.appendCardFlow(txs: List<com.xjtu.toolbox.card.Transaction>, d: Int, detail: Boolean) {
        val spend = txs.filter { it.amount < 0 }.sumOf { -it.amount }
        val income = txs.filter { it.amount > 0 }.sumOf { it.amount }
        append("\n最近${d}天流水（共${txs.size}笔，支出¥${"%.2f".format(spend)}，充值/收入¥${"%.2f".format(income)}）\n") // l10n-ignore
        val full = detail || txs.size <= CARD_DETAIL_ROWS
        if (!full) {
            val out = txs.filter { it.amount < 0 }
            append("按商户支出（前 15）：\n") // l10n-ignore
            out.groupBy { it.displayMerchant }
                .map { (m, l) -> Triple(m, l.size, l.sumOf { -it.amount }) }
                .sortedByDescending { it.third }.take(15)
                .forEach { (m, n, sum) -> append("• $m｜$n 笔｜¥${"%.2f".format(sum)}\n") } // l10n-ignore
            append(if (d > 31) "按月支出：\n" else "按天支出：\n") // l10n-ignore
            out.groupBy { it.time.take(if (d > 31) 7 else 10) }
                .toSortedMap(compareByDescending { it })
                .forEach { (k, l) -> append("• $k｜${l.size} 笔｜¥${"%.2f".format(l.sumOf { -it.amount })}\n") } // l10n-ignore
            append("明细（shown: $CARD_DETAIL_ROWS/${txs.size}）：\n") // l10n-ignore
        } else append("明细：\n") // l10n-ignore
        txs.take(if (full) txs.size else CARD_DETAIL_ROWS).forEach { t ->
            append("${t.time}｜${t.displayMerchant}｜${"%+.2f".format(t.amount)}｜余额 ${"%.2f".format(t.balance)}\n") // l10n-ignore
        }
    }

    private suspend fun getCardInfo(days: Int?, detail: Boolean = false): String {
        return try {
            val source = demo?.student?.campusCard ?: AppCampusCardSource(
                ensureSite(LoginType.CAMPUS_CARD) ?: return loginHint(LoginType.CAMPUS_CARD), env.cardStore,
            )
            // 余额和流水是两个接口、互不依赖：一起取，不先等余额回来再翻流水
            val (info, flow) = kotlinx.coroutines.coroutineScope {
                val flow = days?.let { d ->
                    async {
                        runCatching {
                            // 与校园卡页同一条取数路径（同一个 ncard 接口、80 页上限、allowIncomplete=false）。
                            source.allTransactions(
                                // :core 那条分页编排收 kotlinx-datetime 的日期，这里从 java.time 转过去
                                //（本文件其余地方仍是 java.time，边界转换用 `:app` 的 toKx()，见 util/TimeBridge.kt）
                                startDate = LocalDate.now(CampusZoneId).minusDays(d.coerceIn(1, 180).toLong()).toKx(),
                                endDate = LocalDate.now(CampusZoneId).toKx(),
                                maxPages = 80,
                                allowIncomplete = false,
                            )
                        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    }
                }
                source.card() to flow?.await()
            }
            var transactions = emptyList<com.xjtu.toolbox.card.Transaction>()
            var transactionsLoaded = false
            val text = buildString {
                append("校园卡余额：¥%.2f".format(info.balance)) // l10n-ignore
                if (info.pendingAmount > 0) append("，待入账¥%.2f".format(info.pendingAmount)) // l10n-ignore
                if (info.lostFlag) append("（已挂失）") // l10n-ignore
                if (info.frozenFlag) append("（已冻结）") // l10n-ignore
                if (days != null && flow != null) {
                    val d = days.coerceIn(1, 180)   // 放宽：用户可能要看整月/整学期账单
                    flow.onSuccess { txs ->
                        transactions = txs
                        transactionsLoaded = true
                        if (txs.isEmpty()) append("\n最近${d}天无消费记录。") else appendCardFlow(txs, d, detail) // l10n-ignore
                    }.onFailure {
                        append("\n" + ToolReply.failed("transactions_${d}d", it.message))
                    }
                }
            }.trimEnd()
            pendingWidgets.emitWidget(CardWidget(
                info, transactions, days?.let { DataStrings.current.agentWidgetCardRecentDays(it.coerceIn(1, 180)) }.orEmpty(), transactionsLoaded,
                spend = transactions.filter { it.amount < 0 }.sumOf { -it.amount },
                income = transactions.filter { it.amount > 0 }.sumOf { it.amount },
            ))
            dataCache.writeJson("agent_card", text)
            text
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            agentStaleFallback(dataCache, "agent_card", ToolReply.failed("get_card_info", e.message))
        }
    }

    /**
     * 没点名来源时，按身份挑这个人真正会看的几个站，而不是固定一组：
     * - 本科生：教务处、学生处、实践教学中心，加所在书院；
     * - 研究生：研究生院（教务处、学生处、书院的通知基本与研究生无关）；
     * - 都加 OA 通知和所在学院。
     * 学院 / 书院从本地缓存里取（校园卡、一网通办、学籍档案），不为此联网；取不到就只用校级几个。
     */
    private fun identityNoticeSources(): List<com.xjtu.toolbox.notification.NotificationSource> {
        val src = com.xjtu.toolbox.notification.NotificationSource
        val postgrad = runCatching {
            env.accountType == AccountType.POSTGRADUATE
        }.getOrDefault(false)
        val (profileDept, profileAcademy) = runCatching { env.profileOrgs() }.getOrDefault(null to null)
        val college = listOfNotNull(
            profileDept,
            runCatching { env.cardInfo()?.department }.getOrNull(),
            dataCache.readAs<YwtbIdentity>(YWTB_IDENTITY_KEY, ScheduleCache.TERM_TTL_MS)?.college,
        ).firstNotNullOfOrNull { src.forOrg(it) }
        val academy = if (postgrad) null else src.forOrg(profileAcademy)
        val gs = com.xjtu.toolbox.notification.NotificationSource.GS
        val oa = com.xjtu.toolbox.notification.NotificationSource.OA
        val base = if (postgrad) listOf(gs, oa) else listOf(
            com.xjtu.toolbox.notification.NotificationSource.JWC,
            com.xjtu.toolbox.notification.NotificationSource.XSC,
            com.xjtu.toolbox.notification.NotificationSource.PEC,
            oa,
        )
        return (base + listOfNotNull(college, academy)).distinct()
    }

    private suspend fun getNotifications(source: String?, limit: Int, keyword: String? = null): String {
        return try {
            val all = com.xjtu.toolbox.notification.NotificationSource.entries
            val sources = if (source.isNullOrBlank()) {
                // 按身份挑（见 identityNoticeSources），不并发爬几十个学院官网，又慢又常失败
                identityNoticeSources()
            } else {
                all.filter { it.displayName.contains(source) || source.contains(it.displayName) }
                    .ifEmpty {
                        return ToolReply.notFound("source", source, all.take(12).map { it.displayName })
                    }
            }
            // 告诉模型查了哪几个站：没查到时它能说清范围，用户想看别的站也知道该怎么问
            val scope = sources.joinToString("、") { it.displayName } +
                if (source.isNullOrBlank()) "（按你的身份自动选）" else "" // l10n-ignore
            val api = com.xjtu.toolbox.notification.NotificationApi()
            if (!keyword.isNullOrBlank()) {
                // 站内搜索：查的是各站全站索引，不是本地已抓的那几页（见 NotificationApi.search）
                val found = api.search(sources, keyword)
                val hits = found.items.take(limit.coerceIn(1, 20))
                if (hits.isEmpty()) return if (found.skipped.isNotEmpty()) {
                    ToolReply.failed("get_notifications", "部分来源暂时搜索失败：${found.skipped.joinToString("、") { it.displayName }}；已完成的来源未找到匹配，不能认定全站没有结果。") // l10n-ignore
                } else ToolReply.empty("notifications: $keyword（已查：$scope）") // l10n-ignore
                pendingWidgets.emitWidget(NoticeWidget(hits.map { NoticeWidgetItem(it.title, it.source.displayName, it.date.toString(), it.link, excerpt = it.description, dated = it.dated) }, query = keyword))
                return buildString {
                    append("「$keyword」站内搜索结果（${hits.size}条，按日期从新到旧") // l10n-ignore
                    if (found.skipped.isNotEmpty()) append("；${found.skipped.joinToString("、") { it.displayName }}这次没搜成") // l10n-ignore
                    append("）\n已查：$scope\n") // l10n-ignore
                    hits.forEach { n ->
                        append("${n.dateText}｜${n.source.displayName}｜${n.title}｜${n.link}\n")
                        noticeExcerpt(n.description)?.let { append("  摘要：$it\n") } // l10n-ignore
                    }
                }
            }
            // 限时取：慢的学院站不拖住整轮，到点没回来的写明这次没取到
            val merged = api.getMergedNotificationsWithSkipped(sources, 1, deadlineMs = NOTICE_DEADLINE_MS)
            val list = merged.items
                .sortedByDescending { it.date }
                .take(limit.coerceIn(1, 20))
            val missed = merged.skipped.takeIf { it.isNotEmpty() }?.joinToString("、") { it.displayName }
            if (list.isEmpty()) return ToolReply.empty("notifications（已查：$scope${missed?.let { "；没取到：$it" }.orEmpty()}）") // l10n-ignore
            pendingWidgets.emitWidget(NoticeWidget(list.map { NoticeWidgetItem(it.title, it.source.displayName, it.date.toString(), it.link, excerpt = it.description, dated = it.dated) }))
            val text = buildString {
                append("校内最新通知（${list.size}条）\n已查：$scope\n") // l10n-ignore
                missed?.let { append("这次没取到：$it\n") } // l10n-ignore
                list.forEach { n ->
                    append("${n.dateText}｜${n.source.displayName}｜${n.title}｜${n.link}\n")
                    noticeExcerpt(n.description)?.let { append("  摘要：$it\n") } // l10n-ignore
                }
            }
            dataCache.writeJson("agent_notifications", text)
            text
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            agentStaleFallback(dataCache, "agent_notifications", ToolReply.failed("get_notifications", e.message))
        }
    }

    /** 通知的正文摘要（站点列表页给的那段），压成一行。 */
    private fun noticeExcerpt(raw: String?): String? =
        raw?.replace(Regex("""\s+"""), " ")?.trim()?.takeIf { it.isNotEmpty() }?.take(120)

    private suspend fun getLibraryBooking(): String {
        demo?.library?.let { library ->
            val booking = library.bookingInfo()
            val reservation = booking?.let { "当前预约：${it.area}，座位 ${it.seatId}" } ?: "当前没有预约" // l10n-ignore
            return reservation
        }
        val site = ensureSite(LoginType.LIBRARY)
            ?: return loginHint(LoginType.LIBRARY)
        return try {
            val b = com.xjtu.toolbox.library.LibraryApi(com.xjtu.toolbox.library.AppLibrarySession(site)).getMyBooking()
                ?: return ToolReply.empty("library_booking")
            buildString {
                append("当前图书馆预约：座位 ${b.seatId ?: "?"}") // l10n-ignore
                b.area?.let { append("，$it") }
                b.statusText?.let { append("，状态：$it") } // l10n-ignore
            }
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("get_library.booking", e.message)
        }
    }

    // ── 仲英学辅资料站 ────────────────────────────────────────────────────
    //
    // 资料站是**公开站点**，不带任何校内凭据，所以这三个工具不走 ensureSite。
    // 返回里一律带上 ID，模型才接得下去：search → read，或 browse → browse → read。

    /** 一行条目的统一写法，目录和文件在同一份列表里要能一眼分清。 */
    private fun zyxfLine(e: com.xjtu.toolbox.zyxf.ZyxfApi.Entry): String = buildString {
        if (e.isFolder) {
            append("📁 ${e.name}（目录 ID ${e.id}）") // l10n-ignore
        } else {
            append("📄 ${e.name}（文件 ID ${e.id}") // l10n-ignore
            e.sizeText.takeIf { it.isNotBlank() }?.let { append("，$it") }
            if (!e.readable) append("，不可直接阅读") // l10n-ignore
            append("）")
        }
        e.path.takeIf { it.isNotBlank() }?.let { append("  ← $it") }
    }

    /** 把条目转成卡片。只带 UI 要用的字段，卡片得随会话一起存盘。 */
    private fun zyxfWidgetOf(
        query: String,
        entries: List<com.xjtu.toolbox.zyxf.ZyxfApi.Entry>,
    ) = ZyxfWidget(
        query = query,
        items = entries.take(20).map {
            ZyxfEntryRef(
                id = it.id,
                name = it.name,
                path = it.path,
                sizeText = it.sizeText,
                isFolder = it.isFolder,
            )
        },
    )

    private suspend fun searchZyxf(keyword: String): String = withContext(Dispatchers.IO) {
        if (keyword.isBlank()) return@withContext ToolReply.missing("keyword")
        try {
            val r = com.xjtu.toolbox.zyxf.ZyxfApi.search(keyword)
            if (r.entries.isEmpty()) {
                return@withContext ToolReply.empty("keyword: $keyword")
            }
            pendingWidgets.emitWidget(zyxfWidgetOf(keyword, r.entries))
            buildString {
                append("仲英学辅资料站「$keyword」检索结果（共 ${r.entries.size} 条") // l10n-ignore
                if (r.truncated) append("，服务端已截断") // l10n-ignore
                append("）：\n")
                r.entries.take(25).forEach { append("• ${zyxfLine(it)}\n") }
                append("\ntap_to_download: true")
            }.trimEnd()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("list_zyxf", e.message)
        }
    }

    private suspend fun browseZyxf(folderId: Int): String = withContext(Dispatchers.IO) {
        try {
            val entries = com.xjtu.toolbox.zyxf.ZyxfApi.listFolder(folderId.coerceAtLeast(0))
            val where = if (folderId <= 0) "根目录" // l10n-ignore
                else com.xjtu.toolbox.zyxf.ZyxfApi.breadcrumb(folderId).ifBlank { "目录 $folderId" } // l10n-ignore
            if (entries.isEmpty()) return@withContext "仲英学辅资料站 $where 是空的。" // l10n-ignore
            pendingWidgets.emitWidget(zyxfWidgetOf(where, entries))
            buildString {
                append("仲英学辅资料站 · $where（${entries.size} 项）：\n") // l10n-ignore
                entries.take(40).forEach { append("• ${zyxfLine(it)}\n") }
                if (entries.size > 40) append("…（还有 ${entries.size - 40} 项）\n") // l10n-ignore
                append("\ntap_to_download: true")
            }.trimEnd()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("list_zyxf", e.message)
        }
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
                    if (saved != null) "ok: saved; file: $saved; where: 我的 → 下载管理" else ToolReply.failed("save_file", "download") // l10n-ignore
                }
                "lms" -> {
                    val (name, bytes) = when (val r = lmsAttachmentBytes(ref, file)) {
                        is LmsFile.Ok -> r.name to r.bytes
                        is LmsFile.Error -> return@withContext r.reply
                    }
                    val saved = env.saveDownload(name, bytes)
                    if (saved != null) "ok: saved; file: $name; where: 我的 → 下载管理" else ToolReply.failed("save_file", "write") // l10n-ignore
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
        val booking = if (bookingResult.isSuccess) bookingResult.getOrNull()?.let {
            listOfNotNull(it.area, it.seatId?.let { id -> "座位 $id" }, it.statusText).joinToString(" · ") // l10n-ignore
        } ?: "当前没有预约" else null // l10n-ignore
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
            com.xjtu.toolbox.library.LibraryCampus.entries.firstOrNull { arg.contains(it.displayName) || it.displayName.contains(arg) }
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
            return ToolReply.failed("get_library.campus", "切到${campus.displayName}查询失败") // l10n-ignore
        }
        try {
            // 卡片记在这次调用自己的那份里（并行时是格子）；回写本人预约也对着它
            val mine = pendingWidgets.forThisCall()
            val firstWidget = mine.size
            val result = withContext(Dispatchers.IO) { librarySeatsIn(api, campus, area) }
            for (index in firstWidget until mine.size) {
                (mine[index] as? LibraryWidget)?.let { mine[index] = it.copy(booking = booking) }
            }
            return result + (booking?.let { "\n本人预约：$it" } ?: "") // l10n-ignore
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
                campusId = campus.id, campusName = campus.displayName, areaName = DataStrings.current.agentWidgetLibraryEmptySeats,
                display = WidgetDisplay(view = "summary"),
                areas = areas.map { (code, name) -> LibraryAreaRef(code, name, stats[code]?.available, stats[code]?.total) },
            ))
            return areas.entries.joinToString("\n") { (code, name) -> "$name：空闲 ${stats[code]?.label.orEmpty()}" } // l10n-ignore
        }
        val selected = areas.entries.firstOrNull { (code, name) -> area == code || area in name }
            ?: return ToolReply.notFound("area", area, areas.values)
        val result = library.seats(selected.key) as? com.xjtu.toolbox.library.SeatResult.Success
            ?: return ToolReply.empty("library_seats")
        val free = result.seats.filter { it.available }
        return "${selected.value}：空闲 ${free.size} / ${result.seats.size} 座" + // l10n-ignore
            free.takeIf { it.isNotEmpty() }.orEmpty().joinToString("、", prefix = if (free.isEmpty()) "" else "\n空闲座位：") { it.seatId } // l10n-ignore
    }

    private suspend fun librarySeatsIn(
        api: com.xjtu.toolbox.library.LibraryApi,
        campus: com.xjtu.toolbox.library.LibraryCampus,
        area: String?,
    ): String {
        // 区域按校区各不相同，不能拿兴庆那张写死的表当全集（issue #42）。逐层现拉，
        // 顺带收集每层 scount 里的空座统计，列区域时一并给出，方便直接推荐。
        val discovered = linkedMapOf<String, String>()   // 中文名 → 区域码
        val stats = mutableMapOf<String, com.xjtu.toolbox.library.AreaStats>()
        campus.floorCodes.forEach { floorCode ->
            runCatching { api.getFloorAreas(floorCode) }.getOrNull()?.let { areas ->
                areas.forEach { (code, name) -> discovered[name] = code }
                stats += api.cachedAreaStats.filterKeys { it in areas }
            }
        }
        val areaMap = discovered.ifEmpty { com.xjtu.toolbox.library.LibraryApi.AREA_MAP }
        val where = "${campus.displayName}校区" // l10n-ignore
        if (area.isNullOrBlank()) {
            pendingWidgets.emitWidget(LibraryWidget(
                campusId = campus.id, campusName = campus.displayName, areaName = DataStrings.current.agentWidgetLibraryEmptySeats,
                display = WidgetDisplay(view = "summary"),
                areas = areaMap.map { (name, code) -> LibraryAreaRef(code, name, stats[code]?.available, stats[code]?.total) },
            ))
            val lines = areaMap.entries.map { (name, code) ->
                val s = stats[code]
                when {
                    s == null -> "- $name"
                    !s.isOpen -> "- $name：未开放" // l10n-ignore
                    else -> "- $name：空闲 ${s.available} / ${s.total}" // l10n-ignore
                }
            }
            return "$where 图书馆各区域（按楼层）：\n" + lines.joinToString("\n") // l10n-ignore
        }
        val entry = areaMap.entries.firstOrNull {
            it.key == area || it.key.contains(area) || area.contains(it.key)
        } ?: return ToolReply.notFound("area", area, areaMap.keys)
        return when (val r = api.getSeats(entry.value)) {
            is com.xjtu.toolbox.library.SeatResult.Success -> {
                val free = r.seats.filter { it.available }
                // 平面图卡片：坐标这一枪失败不影响文字答复
                runCatching {
                    val layout = api.getSeatLayout(entry.value)
                    val imageName = com.xjtu.toolbox.library.LibraryPages.planImageNames(entry.value).getValue(null)
                    val cached = env.planImage(imageName) { api.getPlanImage(it) }
                    if (layout.seats.isNotEmpty() && cached != null) {
                        pendingWidgets.emitWidget(
                            LibraryWidget(
                                campusId = campus.id,
                                campusName = campus.displayName,
                                areaCode = entry.value,
                                areaName = entry.key,
                                imageName = imageName,
                                seats = layout.seats,
                            )
                        )
                    }
                }
                buildString {
                    append("$where ${entry.key}：空闲 ${free.size} / 共 ${r.seats.size} 座") // l10n-ignore
                    if (free.isNotEmpty()) append("\n空闲座位（节选）：" + free.take(20).joinToString("、") { it.seatId }) // l10n-ignore
                }
            }
            is com.xjtu.toolbox.library.SeatResult.AuthError -> "登录失效：图书馆" // l10n-ignore
            is com.xjtu.toolbox.library.SeatResult.Error -> ToolReply.failed("get_library.seats", r.message)
        }
    }

    private suspend fun getTextbooks(course: String?, term: String?): String {
        val requestedTerm = term?.takeIf { it.isNotBlank() } ?: cachedTermCode()
        val cacheTermForFallback = requestedTerm.orEmpty()
        return try {
            val api = demo?.session?.source ?: JwxtScheduleApi(
                ensureSite(LoginType.JWXT) ?: return loginHint(LoginType.JWXT),
            )
            val termCode = requestedTerm ?: api.currentTerm()
            runCatching { com.xjtu.toolbox.schedule.ScheduleTermStore.merge(dataCache, api.termNames()) }
            val studentId = env.activeUsername
            if (studentId.isBlank()) return ToolReply.failed("lookup", "no_student_id")
            val books = api.textbooks(studentId, termCode)
            ScheduleCache.writeTextbooks(dataCache, termCode, books)
            textbooksReply(course, termCode, books, cached = false)
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (cacheTermForFallback.isNotBlank()) {
                ScheduleCache.readTextbooks(dataCache, cacheTermForFallback)
                    ?.let { return textbooksReply(course, cacheTermForFallback, it, cached = true) }
            }
            ToolReply.failed("get_textbooks", e.message)
        }
    }

    private fun textbooksReply(course: String?, termCode: String, items: List<com.xjtu.toolbox.schedule.TextbookItem>, cached: Boolean): String {
        val key = course?.trim().orEmpty()
        val filtered = if (key.isBlank()) items else items.filter {
            it.courseName.contains(key, ignoreCase = true) ||
                it.textbookName.contains(key, ignoreCase = true)
        }
        if (filtered.isEmpty()) {
            return ToolReply.empty("textbooks; term: $termCode" + if (key.isBlank()) "" else "; course: $key")
        }
        return buildString {
            if (cached) append("source: cache\n")
            append("${termCode}教材信息") // l10n-ignore
            if (key.isNotBlank()) append("（筛选：$key）") // l10n-ignore
            append("，共${filtered.size}条：\n") // l10n-ignore
            filtered.sortedBy { if (it.hasSubstantiveTextbook) 0 else 1 }.take(30).forEach { appendTextbook(it) }
            if (filtered.size > 30) append("shown: 30/${filtered.size}")
        }.trimEnd()
    }

    private fun StringBuilder.appendTextbook(item: com.xjtu.toolbox.schedule.TextbookItem) {
        append("• ${item.courseName.ifBlank { "未知课程" }}：") // l10n-ignore
        if (!item.hasSubstantiveTextbook) {
            append("无") // l10n-ignore
        } else {
            append("《${item.textbookName}》")
            val meta = buildList {
                if (item.author.isNotBlank()) add(item.author)
                if (item.publisher.isNotBlank()) add(item.publisher)
                if (item.edition.isNotBlank()) add(item.edition)
                if (item.isbn.isNotBlank() && !item.isbn.startsWith("978000000000")) add("ISBN ${item.isbn}")
                if (item.price.isNotBlank()) add("¥${item.price}")
            }
            if (meta.isNotEmpty()) append("（${meta.joinToString(" · ")}）")
        }
        append("\n")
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
                "group_proof" -> api.groupProofCandidates().take(20)
                    .ifEmpty { return ToolReply.empty("group_proof_activities") }
                    .joinToString("\n", "未结束的讲座、报告、分享类活动（逐个 detail 看能否报名）：\n") { ssActivityLine(it) } // l10n-ignore
                "search", null -> api.list(keyword.orEmpty(), when (order) {
                    "hot" -> com.xjtu.toolbox.ss.SsActivityApi.Order.HOT
                    "points" -> com.xjtu.toolbox.ss.SsActivityApi.Order.POINTS
                    else -> com.xjtu.toolbox.ss.SsActivityApi.Order.TIME
                }).ifEmpty { return ToolReply.empty("activities") }.joinToString("\n") { ssActivityLine(it) }
                "mine" -> api.myApplies().ifEmpty { return ToolReply.empty("my_applies") }
                    .joinToString("\n") { listOf("id ${it.activityId}", it.title, it.start, it.activityStatus, "审核 ${it.review}").filter { s -> s.isNotBlank() }.joinToString("｜") } // l10n-ignore
                "detail", "apply", "cancel" -> ssActivityOne(api, action, id, confirmed)
                else -> ToolReply.badValue("action", "group_proof, search, detail, apply, cancel, mine")
            }
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            ToolReply.notLoggedIn(LoginType.SS.label)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed(action ?: "activity", e.message)
        }
    }

    private fun ssActivityLine(a: com.xjtu.toolbox.ss.SsActivity) = listOf(
        "id ${a.id}", a.title, a.status.label, a.start, a.type, a.org, a.nature, a.ability,
        a.points.takeIf { it.isNotBlank() && it != "0" }?.let { "积分 $it" }.orEmpty(), // l10n-ignore
        "${a.participants} 人参与", // l10n-ignore
        if (a.likelyGroupProof) "讲座类，常可开集体活动证明" else "", // l10n-ignore
    ).filter { it.isNotBlank() }.joinToString("｜")

    /** 单个活动：看详情，或核对条件后报名 / 取消（没 [confirmed] 只出确认卡）。 */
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
                if (!confirmed) return confirmCard(if (d.needReview) "报名后需审核" else "") // l10n-ignore
                api.apply(hd)
                "ok: applied; ${d.base.title}${if (d.needReview) "; 需审核，结果看 mine" else ""}" // l10n-ignore
            }
            "cancel" -> {
                if (!d.applied) return ToolReply.failed("cancel", "还没报名") // l10n-ignore
                if (!d.canCancel) return ToolReply.failed("cancel", "这个活动不允许取消报名") // l10n-ignore
                if (!confirmed) return confirmCard("")
                api.cancel(hd)
                "ok: cancelled; ${d.base.title}"
            }
            else -> ssActivityDetailText(d)
        }
    }

    private fun ssActivityDetailText(d: com.xjtu.toolbox.ss.SsActivityDetail): String = buildString {
        append(ssActivityLine(d.base)).append('\n')
        if (d.place.isNotBlank()) append("地点：").append(d.place).append('\n') // l10n-ignore
        if (d.scope.isNotBlank()) append("范围：").append(d.scope).append('\n') // l10n-ignore
        if (d.needApply) {
            append("报名：").append(d.applyStart).append(" 至 ").append(d.applyEnd) // l10n-ignore
            d.quota?.let { append("，名额 ").append(it) } // l10n-ignore
            append("，").append(if (d.applied) "已报名" else d.applyBlocker(com.xjtu.toolbox.util.nowOnCampus()) ?: "现在可一键报名") // l10n-ignore
            append('\n')
        } else append("无需报名\n") // l10n-ignore
        if (d.pointsBreakdown.isNotBlank()) append("积分构成：").append(d.pointsBreakdown).append('\n') // l10n-ignore
        if (d.onsiteSignIn) append("需现场签到（在 App「活动报名」里输验证码）\n") // l10n-ignore
        val body = com.xjtu.toolbox.lms.htmlToPlainText(d.contentHtml).take(1500)
        if (body.isNotBlank()) append("正文：").append(body).append('\n') // l10n-ignore
        if (d.notice.isNotBlank()) append("须知：").append(d.notice.take(500)) // l10n-ignore
    }.trimEnd()

    private suspend fun getCoupons(status: String? = null): String {
        val site = ensureSite(LoginType.COUPON)
            ?: return loginHint(LoginType.COUPON)
        return try {
            val api = com.xjtu.toolbox.coupon.CouponApi(site)
            val filters = when (status?.lowercase()?.trim()) {
                "available", "可领取", "unclaimed" -> listOf(com.xjtu.toolbox.coupon.CouponFilter.AVAILABLE) // l10n-ignore
                "usable", "可用", "可使用" -> listOf(com.xjtu.toolbox.coupon.CouponFilter.USABLE) // l10n-ignore
                else -> listOf(
                    com.xjtu.toolbox.coupon.CouponFilter.AVAILABLE,
                    com.xjtu.toolbox.coupon.CouponFilter.USABLE
                )
            }
            val pages = filters.associateWith { filter -> api.queryCoupons(filter, page = 1, pageSize = 20) }
            if (pages.values.all { it.records.isEmpty() }) return ToolReply.empty("coupons")
            val text = buildString {
                pages[com.xjtu.toolbox.coupon.CouponFilter.AVAILABLE]?.records?.takeIf { it.isNotEmpty() }?.let { records ->
                    append("可领取加餐券（${records.size}张）：\n") // l10n-ignore
                    records.take(20).forEach { c ->
                        append("${c.voucherName}｜面额 ¥${"%.2f".format(c.amountFen / 100.0)}｜${c.startDate}~${c.endDate}\n") // l10n-ignore
                    }
                }
                pages[com.xjtu.toolbox.coupon.CouponFilter.USABLE]?.records?.takeIf { it.isNotEmpty() }?.let { records ->
                    if (isNotEmpty()) append("\n")
                    append("可使用加餐券（${records.size}张）：\n") // l10n-ignore
                    records.take(20).forEach { c ->
                        append("${c.voucherName}｜${c.typeName}｜余额 ¥${"%.2f".format(c.leftAmountFen / 100.0)}｜${c.startDate}~${c.endDate}\n") // l10n-ignore
                    }
                }
            }
            dataCache.writeJson("agent_coupons", text)
            text
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            agentStaleFallback(dataCache, "agent_coupons", ToolReply.failed("get_coupons", e.message))
        }
    }
    /** 校园卡流水超过这么多笔时先给汇总，明细只列最近这么多笔。 */
    private val CARD_DETAIL_ROWS = 60

    /** 活动列表每类最多列几条。 */
    private val LMS_PER_TYPE = 15

    private suspend fun lmsSource(): com.xjtu.toolbox.lms.LmsSource? =
        demo?.lms ?: ensureSite(LoginType.LMS)?.let { com.xjtu.toolbox.lms.AppLmsSource(it) }

    /** 课程列表拿到手顺便落盘，日程里配思源课时读的就是这份。 */
    private suspend fun lmsCourses(source: com.xjtu.toolbox.lms.LmsSource): List<com.xjtu.toolbox.lms.LmsCourseSummary> =
        source.myCourses().also { courses ->
            // 请求失败也会得到空表（见 LmsApi.getMyCourses），空表不覆盖缓存
            if (demo == null && courses.isNotEmpty()) runCatching { com.xjtu.toolbox.lms.StoreLmsCache(dataCache).writeCourses(courses) }
        }

    private suspend fun findLmsCourse(source: com.xjtu.toolbox.lms.LmsSource, ref: LmsRef): LmsCourseHit {
        if (ref.course.isNullOrBlank() && (ref.courseId ?: 0) <= 0) return LmsCourseHit.Error(ToolReply.missing("course"))
        return when (val m = com.xjtu.toolbox.lms.matchLmsCourse(lmsCourses(source), ref.course, ref.courseId)) {
            is com.xjtu.toolbox.lms.LmsCourseMatch.Found -> LmsCourseHit.Ok(
                m.course,
                m.others.takeIf { it.isNotEmpty() }?.let { o -> "same_name_older: " + o.joinToString("; ") { "${it.semesterLabel} id ${it.id}" } },
            )
            is com.xjtu.toolbox.lms.LmsCourseMatch.Ambiguous ->
                LmsCourseHit.Error("error: ambiguous_course; matches: " + m.candidates.joinToString("; ") { it.agentLabel() })
            com.xjtu.toolbox.lms.LmsCourseMatch.NotFound ->
                LmsCourseHit.Error(ToolReply.notFound("course", ref.courseId?.takeIf { it > 0 }?.toString() ?: ref.course.orEmpty()))
        }
    }

    /** 活动：id 优先（测试的 id 为负，与页面一致）；名称完全相同优先，其次互相包含，仍不止一个时返回候选。 */
    private suspend fun findLmsActivity(
        source: com.xjtu.toolbox.lms.LmsSource,
        course: com.xjtu.toolbox.lms.LmsCourseSummary,
        ref: LmsRef,
    ): LmsActivityHit {
        val all = source.courseOutline(course.id).activities
        ref.activityId?.takeIf { it != 0 }?.let { id ->
            return all.firstOrNull { it.id == id }?.let { LmsActivityHit.Ok(it) }
                ?: LmsActivityHit.Error(ToolReply.notFound("activity", "${course.name} / id $id"))
        }
        val key = ref.activity?.trim().orEmpty()
        if (key.isEmpty()) return LmsActivityHit.Error(ToolReply.missing("activity"))
        val hits = all.filter { it.title == key }
            .ifEmpty { all.filter { it.title.contains(key, ignoreCase = true) || key.contains(it.title, ignoreCase = true) } }
        return when (hits.size) {
            0 -> LmsActivityHit.Error(ToolReply.notFound("activity", "${course.name} / $key"))
            1 -> LmsActivityHit.Ok(hits.single())
            else -> LmsActivityHit.Error("error: ambiguous_activity; matches: " + hits.take(10).joinToString("; ") { "${it.title}（id ${it.id}）" })
        }
    }

    /** 学校待办（没交的）与盘上的作业截止记录；本端不支持待办时 [pending] 为 null。 */
    private class LmsDueView(val pending: List<com.xjtu.toolbox.lms.LmsTodo>?, val stored: List<com.xjtu.toolbox.lms.LmsDue>)

    private suspend fun lmsDueView(source: com.xjtu.toolbox.lms.LmsSource): LmsDueView = LmsDueView(
        pending = source.todos(),
        stored = if (demo != null) emptyList()
        else com.xjtu.toolbox.lms.LmsDueStore.load(com.xjtu.toolbox.account.AccountContext.activeAccountId.orEmpty()),
    )

    /**
     * 交没交：在待办里就是没交；不在待办、截止还没到就是交了；截止已过看盘上记录，没有就不说。
     * 测试和作业编号各自独立，按（课、类型、编号）对；测试换成页面用的负数编号（[com.xjtu.toolbox.lms.lmsExamActivityId]）。
     */
    private fun LmsDueView.submitted(a: com.xjtu.toolbox.lms.LmsActivity, courseId: Int): Boolean? {
        val exam = a.type == com.xjtu.toolbox.lms.LmsActivityType.EXAM
        if (a.type != com.xjtu.toolbox.lms.LmsActivityType.HOMEWORK && !exam) return null
        val todos = pending ?: return null
        if (todos.any { it.courseId == courseId && lmsTodoActivityId(it) == a.id }) return false
        val due = a.dueRaw()?.let { lmsInstant(it) } ?: return null
        if (due > kotlin.time.Clock.System.now()) return true
        return stored.firstOrNull { it.courseId == courseId && it.exam == exam && lmsDueActivityId(it) == a.id }?.submitted
    }

    private fun lmsTodoActivityId(t: com.xjtu.toolbox.lms.LmsTodo): Int? = when (t.type) {
        com.xjtu.toolbox.lms.LmsActivityType.EXAM.value -> com.xjtu.toolbox.lms.lmsExamActivityId(t.id)
        com.xjtu.toolbox.lms.LmsActivityType.HOMEWORK.value -> t.id
        else -> null
    }

    private fun lmsDueActivityId(d: com.xjtu.toolbox.lms.LmsDue): Int =
        if (d.exam) com.xjtu.toolbox.lms.lmsExamActivityId(d.activityId) else d.activityId

    private suspend fun getLmsCourses(): String {
        val source = lmsSource() ?: return loginHint(LoginType.LMS)
        return try {
            val courses = lmsCourses(source)
            if (courses.isEmpty()) return ToolReply.empty("lms_courses")
            val today = com.xjtu.toolbox.util.todayOnCampus()
            val current = com.xjtu.toolbox.lms.currentLmsSemester(today)
            val terms = com.xjtu.toolbox.lms.lmsTerms(courses)
            buildString {
                append("思源学堂课程（${courses.size} 门，${terms.size} 个学期）｜今天 $today｜当前学期 $current") // l10n-ignore
                if (terms.none { it.label == current }) append("（没有这学期的课）") // l10n-ignore
                append('\n')
                terms.forEach { t ->
                    append("【${t.label}")
                    if (t.label == current) append("｜当前") // l10n-ignore
                    if (t.start != null || t.end != null) append("｜${t.start ?: "?"} ~ ${t.end ?: "?"}")
                    if (t.label == current) t.progress(today)?.let { append("｜$it") }
                    append("】\n")
                    t.courses.forEach { c ->
                        append("• ${c.name}（id ${c.id}）")
                        if (c.instructors.isNotEmpty()) append("｜${c.instructorNames}")
                        append('\n')
                    }
                }
            }.trimEnd()
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("get_lms.courses", e.message)
        }
    }

    private suspend fun getLmsActivities(ref: LmsRef): String {
        val source = lmsSource() ?: return loginHint(LoginType.LMS)
        return try {
            val c = when (val hit = findLmsCourse(source, ref)) {
                is LmsCourseHit.Ok -> hit
                is LmsCourseHit.Error -> return hit.reply
            }
            val course = c.course
            // 活动和待办是两次请求，一起发
            val (outline, due) = kotlinx.coroutines.coroutineScope {
                val due = async {
                    runCatching { lmsDueView(source) }
                        .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                        .getOrElse { LmsDueView(null, emptyList()) }
                }
                source.courseOutline(course.id) to due.await()
            }
            val acts = outline.activities
            if (acts.isEmpty()) return ToolReply.empty("lms_activities; course: ${course.agentLabel()}")
            buildString {
                c.note?.let { append(it).append('\n') }
                append("${course.agentLabel()} 活动（${acts.size} 项，时间为北京时间）：\n") // l10n-ignore
                acts.groupBy { it.type }.forEach { (t, list) ->
                    append("【${agentLmsTypeName(t)}")
                    if (list.size > LMS_PER_TYPE) append("｜shown: $LMS_PER_TYPE/${list.size}")
                    append("】\n")
                    list.take(LMS_PER_TYPE).forEach { a ->
                        append("• ${a.title}（id ${a.id}）")
                        a.agentTimeText().takeIf { it.isNotEmpty() }?.let { append("｜$it") }
                        (outline.homeworkSubmitted[a.id] ?: due.submitted(a, course.id))?.let { append(if (it) "｜已交" else "｜未交") } // l10n-ignore
                        append("\n")
                    }
                }
            }.trimEnd()
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("get_lms.activities", e.message)
        }
    }

    /**
     * 作业与测试汇总：没交的取学校待办（一次请求，只含没交的）；最近交过、截止过的取盘上记录。
     * 本端不支持待办时，只扫当前学期的课。
     */
    private suspend fun getLmsAssignments(): String {
        val source = lmsSource() ?: return loginHint(LoginType.LMS)
        return try {
            val view = lmsDueView(source)
            val pending = view.pending ?: return lmsAssignmentsByScan(source)
            val now = kotlin.time.Clock.System.now()
            val shown = pending.filter { it.type == com.xjtu.toolbox.lms.LmsActivityType.HOMEWORK.value || it.type == com.xjtu.toolbox.lms.LmsActivityType.EXAM.value }
                .sortedBy { it.endTime?.let { lmsInstant(it) } ?: kotlin.time.Instant.DISTANT_FUTURE }
            val pendingKeys = shown.map { it.courseId to lmsTodoActivityId(it) }.toSet()
            val recent = view.stored.filter { it.courseId to lmsDueActivityId(it) !in pendingKeys }
                .filter { it.submitted || lmsInstant(it.deadline)?.let { d -> d < now } == true }
                .sortedByDescending { it.deadline }
            buildString {
                append("思源待交（学校待办，${shown.size} 项，时间为北京时间）：\n") // l10n-ignore
                if (shown.isEmpty()) append("（无）\n") // l10n-ignore
                shown.forEach { t ->
                    append("• [${t.courseName}] ${t.title}（${agentLmsTypeName(com.xjtu.toolbox.lms.LmsActivityType.fromString(t.type))}；course_id ${t.courseId}，activity_id ${lmsTodoActivityId(t)}）")
                    lmsAgentTime(t.endTime)?.let { append("｜截止 $it") } // l10n-ignore
                    append('\n')
                }
                if (recent.isNotEmpty()) {
                    append("已交或已截止（本机记录）：\n") // l10n-ignore
                    recent.take(20).forEach { d ->
                        append("• [${d.courseName}] ${d.title}｜${if (d.submitted) "已交" else "已截止、未见提交"}") // l10n-ignore
                        lmsAgentTime(d.deadline)?.let { append("｜截止 $it") } // l10n-ignore
                        append('\n')
                    }
                }
            }.trimEnd()
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("get_lms.assignments", e.message)
        }
    }

    private suspend fun lmsAssignmentsByScan(source: com.xjtu.toolbox.lms.LmsSource): String {
        val terms = com.xjtu.toolbox.lms.lmsTerms(lmsCourses(source))
        val current = com.xjtu.toolbox.lms.currentLmsSemester(com.xjtu.toolbox.util.todayOnCampus())
        val term = terms.firstOrNull { it.label == current } ?: return ToolReply.empty("lms_assignments; term: $current")
        // 每门课一个请求：限 4 个同时发，不再一门一门排队
        val gate = kotlinx.coroutines.sync.Semaphore(4)
        val outlines = kotlinx.coroutines.coroutineScope {
            term.courses.map { c ->
                async {
                    c to gate.withPermit {
                        runCatching { source.courseOutline(c.id).activities }
                            .onFailure { if (it is kotlinx.coroutines.CancellationException || it is com.xjtu.toolbox.auth.AuthExpiredException) throw it }
                    }
                }
            }.map { it.await() }
        }
        val failed = outlines.filter { it.second.isFailure }.map { it.first.name }
        val due = outlines.flatMap { (c, result) ->
            result.getOrElse { emptyList() }
                .filter { it.type == com.xjtu.toolbox.lms.LmsActivityType.HOMEWORK || it.type == com.xjtu.toolbox.lms.LmsActivityType.EXAM }
                .map { c to it }
        }
        val failedNote = failed.takeIf { it.isNotEmpty() }?.let { "failed_courses: ${it.joinToString("、")}\n" }.orEmpty()
        if (due.isEmpty()) return failedNote + ToolReply.empty("lms_assignments; term: ${term.label}")
        val sorted = due.sortedBy { it.second.dueRaw() ?: "9999" }
        return buildString {
            append(failedNote)
            append("${term.label} 思源作业与测试（${sorted.size} 项，时间为北京时间）") // l10n-ignore
            if (sorted.size > 25) append("｜shown: 25/${sorted.size}")
            append("：\n")
            sorted.take(25).forEach { (c, a) ->
                append("• [${c.name}] ${a.title}（${agentLmsTypeName(a.type)}；course_id ${c.id}，activity_id ${a.id}）")
                a.agentTimeText().takeIf { it.isNotEmpty() }?.let { append("｜$it") }
                append("\n")
            }
        }.trimEnd()
    }

    private suspend fun getLmsActivityDetail(ref: LmsRef): String {
        val source = lmsSource() ?: return loginHint(LoginType.LMS)
        return try {
            val courseHit = when (val hit = findLmsCourse(source, ref)) {
                is LmsCourseHit.Ok -> hit
                is LmsCourseHit.Error -> return hit.reply
            }
            val c = courseHit.course
            val brief = when (val hit = findLmsActivity(source, c, ref)) {
                is LmsActivityHit.Ok -> hit.activity
                is LmsActivityHit.Error -> return hit.reply
            }
            val a = if (brief.type == com.xjtu.toolbox.lms.LmsActivityType.EXAM) brief else source.activityDetail(brief.id, brief)
            val files = a.uploads.map { LmsFileRef(it.id, it.name, it.readableSize) } +
                a.submissionList?.list?.firstOrNull()?.uploads.orEmpty().map { LmsFileRef(it.id, it.name, it.readableSize, mine = true) }
            if (files.isNotEmpty()) pendingWidgets.emitWidget(LmsFileWidget(c.name, a.title, c.id, brief.id, files.distinctBy { it.id }))
            buildString {
                courseHit.note?.let { append(it).append('\n') }
                append("${c.agentLabel()} ${agentLmsTypeName(a.type)}详情：${a.title}（id ${a.id}；时间为北京时间）\n") // l10n-ignore
                lmsAgentTime(a.startTime)?.let { append("开始：$it\n") } // l10n-ignore
                lmsAgentTime(a.visibleStartAt)?.let { append("可见：$it\n") } // l10n-ignore
                a.agentTimeText().takeIf { it.isNotEmpty() }?.let { append("$it\n") }
                if (a.isClosed) append("已关闭\n") // l10n-ignore
                if (a.type == com.xjtu.toolbox.lms.LmsActivityType.HOMEWORK) {
                    when {
                        a.nonSubmitTimes -> append("提交次数：不限\n") // l10n-ignore
                        a.submitTimes != null -> append("提交次数上限：${a.submitTimes}，已交 ${a.userSubmitCount} 次\n") // l10n-ignore
                    }
                }
                // 跨模块无法 smart cast：先落成本地 val
                val desc = a.description
                if (!desc.isNullOrBlank()) append("说明：${org.jsoup.Jsoup.parse(desc).text().take(1200)}\n") // l10n-ignore
                if (a.uploads.isNotEmpty()) {
                    append("附件：\n") // l10n-ignore
                    a.uploads.forEach { u ->
                        append("• ${u.name}（${u.readableSize}；file=${u.id}）")
                        val url = u.downloadUrl.ifBlank { u.attachmentUrl.ifBlank { u.previewUrl } }
                        if (url.isNotBlank()) append(" $url")
                        append("\n")
                    }
                }
                a.submissionList?.list?.firstOrNull()?.let { s ->
                    append("提交状态：${s.statusLabel}，分数：${s.scoreDisplay}\n") // l10n-ignore
                    if (s.content.isNotBlank()) append("提交内容：${org.jsoup.Jsoup.parse(s.content).text().take(800)}\n") // l10n-ignore
                    if (s.uploads.isNotEmpty()) append("我的提交附件：${s.uploads.joinToString("、") { "${it.name}（file=${it.id}）" }}\n") // l10n-ignore
                    if (s.instructorComment.isNotBlank()) append("教师评语：${s.instructorComment}\n") // l10n-ignore
                }
            }.trimEnd()
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("get_lms_activity", e.message)
        }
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
        val c = when (val hit = findLmsCourse(source, ref)) {
            is LmsCourseHit.Ok -> hit.course
            is LmsCourseHit.Error -> return LmsFile.Error(hit.reply)
        }
        val brief = when (val hit = findLmsActivity(source, c, ref)) {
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
        val site = ensureSite(LoginType.FITNESS)
            ?: return loginHint(LoginType.FITNESS)
        return try {
            val api = com.xjtu.toolbox.fitness.FitnessApi(site)
            val years = api.years()
            val selected = pickFitnessYear(years, year)
            if (selected == null) {
                val opts = orderedFitnessYears(years)
                    .mapNotNull { it.yearValue() }
                    .distinct()
                return ToolReply.notFound("year", year.orEmpty(), opts.map { it.toString() })
            }
            val score = api.score(selected.yearNum)
            buildString {
                append("体测成绩（${selected.name}）：${score.studentName} ${score.studentNumber}\n") // l10n-ignore
                append("总分：${score.totalScore}，等级：${score.totalGrade}\n") // l10n-ignore
                if (score.reportStatus.isNotBlank()) append("状态：${score.reportStatus}\n") // l10n-ignore
                score.items.forEach { item ->
                    append("• ${item.name}: ${item.value}")
                    if (item.grade.isNotBlank()) append("（${item.grade}）")
                    append("\n")
                }
            }.trimEnd()
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("get_fitness_score", e.message)
        }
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
        val maxWeeks = 20
        val week = com.xjtu.toolbox.schedule.TermWeeks.weekOf(termStart.toKx(), day.toKx())
        if (week !in 1..maxWeeks) {
            return ToolReply.outOfRange("date", "current term $termCode, weeks 1-$maxWeeks (from $termStart)")
        }
        // weeks 给了就按周重复（星期取 date 那天），否则只加 date 所在的这一周
        val weekList = weeks?.takeIf { it.isNotBlank() }
            ?.let { com.xjtu.toolbox.schedule.parseWeeksString(it).filter { w -> w in 1..maxWeeks } }
            ?.ifEmpty { return ToolReply.badFormat("weeks", "如 3-5,8，范围 1-$maxWeeks") } // l10n-ignore
            ?: listOf(week)

        // 节次和日程页自建日程同一个算法：按学校作息表换算，下课那一刻不多占下一节
        val startSection = kotlin.math.floor(com.xjtu.toolbox.schedule.XjtuTime.sectionScaleOf(startMin)).toInt()
            .coerceIn(1, com.xjtu.toolbox.schedule.MAX_SECTIONS)
        val endSection = (kotlin.math.ceil(com.xjtu.toolbox.schedule.XjtuTime.sectionScaleOf(endMin)).toInt() - 1)
            .coerceIn(startSection, com.xjtu.toolbox.schedule.MAX_SECTIONS)
        val accountId = com.xjtu.toolbox.account.AccountContext.activeAccountId ?: ""
        val entity = com.xjtu.toolbox.schedule.CustomCourse(
            accountId = accountId,
            courseName = name,
            location = location?.trim().orEmpty(),
            weekBits = (1..maxWeeks).joinToString("") { w -> if (w in weekList) "1" else "0" },
            dayOfWeek = day.dayOfWeek.value,
            startSection = startSection,
            endSection = endSection,
            startMinuteOfDay = startMin,
            endMinuteOfDay = endMin,
            termCode = termCode,
            note = com.xjtu.toolbox.schedule.encodeAgendaNote(note.orEmpty()),
        )

        val dao = env.customCourses
        val conflicts = mutableListOf<String>()
        dao.getConflicts(accountId, termCode, entity.dayOfWeek, 1, com.xjtu.toolbox.schedule.MAX_SECTIONS)
            .filter { com.xjtu.toolbox.schedule.CustomCourseConflicts.conflicts(entity.toCourseItem(), it.toCourseItem(), sameTerm = entity.termCode == it.termCode) }
            .forEach { other ->
                val shared = com.xjtu.toolbox.schedule.CustomCourseConflicts.sharedWeeks(entity.weekBits, other.weekBits)
                conflicts += "${other.courseName}（自建，${com.xjtu.toolbox.schedule.CustomCourseConflicts.describeWeeks(shared)}）" // l10n-ignore
            }
        // 正式课按真实上课时刻比：节次换算成钟点，夏季 / 冬季作息按 date 所在月份
        val summer = XjtuTime.isSummerTime(day.monthValue)
        val official = ScheduleCache.readCourses(dataCache, termCode).orEmpty()
        official.filter { it.dayOfWeek == entity.dayOfWeek }.forEach { c ->
            val (cStart, cEnd) = c.clockMinutes(summer)
            if (startMin < cEnd && cStart < endMin) {
                val shared = com.xjtu.toolbox.schedule.CustomCourseConflicts.sharedWeeks(entity.weekBits, c.weekBits)
                if (shared.isNotEmpty()) {
                    conflicts += "${c.courseName}（课程，${com.xjtu.toolbox.schedule.CustomCourseConflicts.describeWeeks(shared)}）" // l10n-ignore
                }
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
                "weeks: ${com.xjtu.toolbox.schedule.CustomCourseConflicts.describeWeeks(weekList.sorted())}" +
                if (conflicts.isNotEmpty()) "; overlaps_kept: ${conflicts.joinToString("；")}" else ""
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("add_schedule_event", e.message)
        }
    }
}

/** 小岱取通知最多等这么久：学院站偶尔很慢，到点没回来的写明没取到，不拖住整轮。 */
private const val NOTICE_DEADLINE_MS = 6_000L
