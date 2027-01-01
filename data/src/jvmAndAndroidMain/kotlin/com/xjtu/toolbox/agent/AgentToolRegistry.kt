package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.ProvinceCode
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.calendar.SchoolCalendarApi
import com.xjtu.toolbox.card.AppCampusCardSource
import com.xjtu.toolbox.coupon.CouponApi
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.emptyroom.StudySeatHooks
import com.xjtu.toolbox.faculty.FacultyApi
import com.xjtu.toolbox.fitness.FitnessApi
import com.xjtu.toolbox.lms.AppLmsSource
import com.xjtu.toolbox.lms.LmsDueStore
import com.xjtu.toolbox.lms.LmsSource
import com.xjtu.toolbox.notification.NotificationApi
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.AppSchoolCourseSource
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.readAs
import com.xjtu.toolbox.schedule.writeAs
import com.xjtu.toolbox.score.ScoreReportApi
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.zyxf.ZyxfAgentQuery
import com.xjtu.toolbox.zyxf.ZyxfApi
import com.xjtu.toolbox.zyxf.breadcrumb
import com.xjtu.toolbox.zyxf.download
import com.xjtu.toolbox.zyxf.listFolder
import com.xjtu.toolbox.zyxf.readBytes
import com.xjtu.toolbox.zyxf.search
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** 演示账号能用的工具：查询之外只有偏好、打开页面和看当前页。 */
private val DEMO_TOOLS = setOf(
    "get_calendar", "get_schedule", "get_exam_schedule", "search_school_courses", "get_empty_rooms",
    "get_attendance", "get_grades", "get_card_info", "get_notifications", "search_yellow_page", "find_faculty",
    "get_library", "list_zyxf", "read_zyxf_file", "get_textbooks", "get_lms", "get_lms_activity", "preference",
    "open_page", "read_current_page",
)

/**
 * 安卓和桌面的小岱工具层。查询全在 `:feature:agent` 的公共查询里，这里只把 [AgentToolEnv] 里的会话、缓存接给它们，
 * 并实现这两端自己的动作：读文档、存文件、加日程、记座位、改设置、设闹钟。
 *
 * 不碰学校系统的预订和支付接口；活动报名要用户点确认卡片。同一站点会话由 [CampusQueries] 复用。
 */
class AgentToolRegistry(
    private val env: AgentToolEnv,
    /** 记住的用户偏好（[AgentMemory]）：宿主可以换一份落盘实现，见那个类的 KDoc。 */
    memory: AgentMemory = AgentMemory(),
    /** 端上的能力槽位（见 `:feature:agent` 的 [AgentHost]）：闹钟、应用设置那几档由它接。 */
    private val host: AgentHost,
    allowInteractiveLogin: Boolean = false,
    /** 教师检索（公开站点）；测试可换成夹具。 */
    private val faculty: FacultyApi = FacultyApi(),
    /** DeepSeek Key（同联网搜索），给扫描页和老式 doc/ppt 做 OCR；空串则只在本机读。 */
    ocrKey: String = "",
    private val demo: DemoScheduleHost? = null,
) : AgentToolBase(memory, allowInteractiveLogin, Dispatchers.IO) {
    /** 缓存、会话都是创建时那个账号的，之后换了账号这份工具就作废。 */
    private val account: String? = demo?.login?.accountId ?: AccountContext.activeAccountId

    override fun isCurrent(): Boolean = demo != null || AccountContext.activeAccountId == account
    override val seatAccount: String? get() = account
    override val appSettings: AgentAppSettings?
        get() = host.appSettings?.takeIf { interactive && demo == null && AgentCapability.APP_SETTINGS in host.honored }

    private val campus = CampusQueries(
        env.sessionManager, env.cache, env.customCourses, SchoolCalendarApi(), allowInteractiveLogin, ::isCurrent,
    )
    private val rooms: RoomAgentQueries = demo?.let { demoAgentRooms(it, memory) } ?: campus.rooms(
        store = env.emptyRoomStore,
        sourcePref = { keyValueStore("empty_room").getString("empty_room_source") },
        here = env::locate,
        preferredCampus = memory::preferredCampus,
        profileCampus = env::profileCampus,
        seatAccount = { account },
    )
    private val materials = ZyxfAgentQuery(
        search = { ZyxfApi.search(it) },
        folder = { id, sort, desc -> ZyxfApi.listFolder(id, sort, desc) },
        breadcrumb = { ZyxfApi.breadcrumb(it) },
    )
    private val documents = AgentDocumentCache()
    private val ocr = ocrKey.takeIf { it.isNotBlank() }?.let { DeepSeekOcr(it) }

    private val queries: AcademicQueries = demo?.let {
        demoAgentQueries(it, memory, ::notices, ::yellowPage, ::findFaculty, ::listMaterials)
    } ?: AcademicQueries(
        schedule = { name, args -> campus.schedule(name, args, ::lmsLinks, ::calendarNote) },
        grades = ::grades,
        calendar = campus::calendar,
        textbooks = ::textbooks,
        notices = ::notices,
        rooms = { args -> rooms.answer(args).let { ScheduleAgentResult(it.text, it.widget) } },
        yellowPage = ::yellowPage,
        schoolCourses = ::schoolCourses,
        attendance = { limit ->
            campus.query(LoginType.ATTENDANCE) { AttendanceAgentQuery.query(AppAttendanceSource(it), env.cache, limit, ::isCurrent) }
        },
        fitness = { year ->
            campus.query(LoginType.FITNESS) { ScheduleAgentResult(fitnessAgentQuery(FitnessApi(it), year, ::isCurrent)) }.text
        },
        coupons = { status ->
            campus.query(LoginType.COUPON) {
                ScheduleAgentResult(CouponAgentQuery.read(status, env.cache, CouponApi(it)::queryCoupons, ::isCurrent))
            }.text
        },
        library = { args -> campus.query(LoginType.LIBRARY) { AgentLibraryLookup(it, env, memory).query(args) } },
        card = { days, detail ->
            campus.query(LoginType.CAMPUS_CARD) {
                CardAgentQuery.query(AppCampusCardSource(it, env.cardStore), env.cache, days, detail, ::isCurrent)
            }
        },
        materials = ::listMaterials,
        faculty = ::findFaculty,
        lms = { name, args -> campus.query(LoginType.LMS) { lms(AppLmsSource(it)).query(name, args) } },
        appGuide = { APP_GUIDE },
        advisor = { env.advisorContacts().takeIf { it.isNotEmpty() }?.joinToString("\n") ?: ToolReply.empty("advisor_contact") },
        activity = { args ->
            campus.query(LoginType.SS) {
                ScheduleAgentResult(SsActivityAgentQuery(SsActivityApi(it)).query(
                    args.argStr("action").orEmpty(), args.argStr("keyword"), args.argStr("id"), args.argStr("order"),
                ))
            }.text
        },
    )

    // 工具表本身在 `:feature:agent` 的 `AgentToolCatalog`，这里只把端上声明的能力递过去：没列进 `honored` 的档一个字都不画
    override val toolDefinitions: String = agentToolDefinitions(host.honored, appSettings).let { definitions ->
        if (demo == null) definitions
        else JsonArray(AppJson.parseToJsonElement(definitions).jsonArray.filter { AgentToolDeck.nameOf(it.jsonObject) in DEMO_TOOLS }).toString()
    }

    override suspend fun run(name: String, args: JsonObject): String {
        // 工具表里没画的那几档直接回 not_found：模型可能凭旧对话里的记忆调过来（那一段历史是在别的端上生成的）
        val honored = AgentCapability.ofTool(name)?.let { it in host.honored } ?: true
        if (!honored || (demo != null && name !in DEMO_TOOLS)) return ToolReply.notFound("tool", name)
        return when (name) {
            "preference" -> memory.handleTool(args)
            "open_page" -> openPage(args, env::canOpen)
            "read_current_page" -> currentPage(args, host::imageDataUri)
            "set_alarm" -> host.setAlarm(args.argInt("hour"), args.argInt("minute"), args.argStr("message"), args.argStr("days"))
            "add_schedule_event" -> addScheduleEvent(args)
            "read_zyxf_file" -> readMaterial(args)
            "save_file" -> saveFile(args)
            "get_empty_rooms" -> AgentSeatAction.of(args)?.let { changeSeat(it, args) } ?: answer(queries, name, args)
            "get_lms_activity" -> if (args.argStr("file").isNullOrBlank()) answer(queries, name, args) else readAttachment(args)
            "activity" -> activity(args)
            else -> answer(queries, name, args)
        }
    }

    // ── 查询的数据从哪来 ──

    private suspend fun grades(term: String?): AgentGradesResult {
        val site = campus.site(LoginType.JWXT)
        val session = site.session ?: return AgentGradesResult(site.problem)
        val studentId = env.activeUsername.ifBlank { return AgentGradesResult(ToolReply.failed("lookup", "no_student_id")) }
        return GradesAgentQuery.query(term, env.cache, ::isCurrent) { ScoreReportApi(session).getReportedGrade(studentId) }
    }

    private suspend fun textbooks(course: String?, term: String?): ScheduleAgentResult {
        val site = campus.site(LoginType.JWXT)
        return ScheduleAgentResult(TextbookAgentQuery.load(
            course, term, env.cache, env.activeUsername,
            source = { site.session?.let(::JwxtScheduleApi) },
            isCurrent = ::isCurrent,
            unavailable = { site.problem },
        ))
    }

    private suspend fun schoolCourses(args: JsonObject): String {
        var problem = ""
        return SchoolCourseAgentQuery.search(
            args,
            open = {
                val site = campus.site(LoginType.JWXT)
                problem = site.problem
                site.session?.let { AppSchoolCourseSource(it) }
            },
            isCurrent = ::isCurrent,
            unavailable = { problem },
        )
    }

    private suspend fun notices(args: JsonObject): ScheduleAgentResult {
        val api = NotificationApi()
        return AgentNoticeQueries(
            env.cache,
            identityNoticeSources = {
                val (department, academy) = env.profileOrgs()
                // 学院从本地缓存里取，不为此联网；取不到就只用校级几个站
                val departments = listOfNotNull(
                    department, env.cardInfo()?.department,
                    env.cache.readAs<YwtbIdentity>(YWTB_IDENTITY_KEY, ScheduleCache.TERM_TTL_MS)?.college,
                )
                AgentNoticeQueries.sources(env.accountType == AccountType.POSTGRADUATE, departments, academy)
            },
            latest = { sources, deadline -> api.getMergedNotificationsWithSkipped(sources, 1, deadlineMs = deadline) },
            search = { sources, keyword -> api.search(sources, keyword) },
        ).query(args)
    }

    private suspend fun yellowPage(query: String?, category: String?, limit: Int): String =
        yellowPageAgentQuery(env.yellowPage(), query, category, limit)

    private suspend fun findFaculty(args: JsonObject): String =
        FacultyAgentQuery.query(args) { query, limit -> faculty.searchAll(query, limit = limit) }

    private suspend fun listMaterials(args: JsonObject): ScheduleAgentResult = materials.query(args, canSave = true)

    private fun lms(source: LmsSource) = LmsAgentQueries(
        source, env.cache.takeIf { demo == null },
        storedDues = { if (demo != null) emptyList() else LmsDueStore.load(account.orEmpty()) },
        includeLinks = true,
    )

    /** 只读本机缓存（思源课程表、作业截止记录），不联网。 */
    private suspend fun lmsLinks(): ScheduleAgentQueries.LmsLinks? =
        cachedScheduleLmsLinks(env.cache, account.orEmpty(), ::isCurrent, loadDues = LmsDueStore::load)

    /** 系统日历里 [from] 起 [days] 天的日程，一条一行；用户没允许或没有时空串。 */
    private suspend fun calendarNote(from: LocalDate, days: Int, term: String, startDate: LocalDate): String {
        val (begin, end) = SystemCalendarRules.queryWindow(from, days)
        val events = env.systemCalendar(begin, end)
        if (events.isEmpty()) return ""
        return systemCalendarNote(from, days, startDate, events, env.customCourses.getByTerm(account.orEmpty(), term))
    }

    // ── 用户画像 ──

    /** 一网通办拉到的身份。姓名、学院都是死数据，记下来免得为它反复联网。 */
    @Serializable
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
        val enrolled = ProvinceCode.enrollYear(sid, todayOnCampus().year)
        if (sid.isNotBlank() && !(sid.length == 11 && sid.startsWith("1"))) {
            lines.add(studentIdLine(sid, enrolled))
            if (enrolled != null) ProvinceCode.of(sid)?.let { lines.add("- 生源地：${it}省（学号省码${sid.substring(3, 5)}）") } // l10n-ignore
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
            env.cache.readAs<YwtbIdentity>(YWTB_IDENTITY_KEY, ScheduleCache.TERM_TTL_MS)?.let { id ->
                if (name.isNullOrBlank()) name = id.name.takeIf { it.isNotBlank() }
                if (college.isNullOrBlank()) college = id.college.takeIf { it.isNotBlank() }
            }
        }
        if (allowNetwork && (name.isNullOrBlank() || college.isNullOrBlank())) {
            campus.site(LoginType.YWTB).session?.let { ywtbSite ->
                runCatching { env.ywtbIdentity(ywtbSite) }.getOrNull()?.let { (userName, organization) ->
                    if (name.isNullOrBlank()) name = userName.takeIf { it.isNotBlank() }
                    if (college.isNullOrBlank()) college = organization.takeIf { it.isNotBlank() }
                    val fetchedName = name.orEmpty()
                    val fetchedCollege = college.orEmpty()
                    if (fetchedName.isNotBlank() || fetchedCollege.isNotBlank()) {
                        runCatching { env.cache.writeAs(YWTB_IDENTITY_KEY, YwtbIdentity(fetchedName, fetchedCollege)) }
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
        val term = ScheduleCache.readCurrentTerm(env.cache)?.split("-")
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

    // ── 动作 ──

    private suspend fun changeSeat(action: AgentSeatAction, args: JsonObject): String {
        // 工具表里没画这个参数的地方（插件、演示）传过来也不写：那边没有确认弹窗
        if (AgentCapability.STUDY_SEAT !in host.honored) return ToolReply.failed("study_seat", "not_supported")
        return rooms.changeSeat(
            action, args.argStr("room")?.trim(), args.argStr("campus"), account,
            canRemind = demo == null && StudySeatHooks.canRemind(), current = ::isCurrent,
        )
    }

    private suspend fun addScheduleEvent(args: JsonObject): String =
        agentAddScheduleEvent(args, account.orEmpty(), env.cache, env.customCourses, { campus.loadSchedule(null) }, ::isCurrent)
            .also { if (it.startsWith("ok:")) env.onScheduleEventAdded() }

    /** 智慧社区的登录失效只回给模型，不停下整轮。 */
    private suspend fun activity(args: JsonObject): String = try {
        val action = args.argStr("action")
        if (action == "apply" || action == "cancel") changeActivity(action, args) else answer(queries, "activity", args)
    } catch (_: AuthExpiredException) {
        ToolReply.notLoggedIn(LoginType.SS.label)
    }

    private suspend fun changeActivity(action: String, args: JsonObject): String {
        val site = campus.site(LoginType.SS)
        val session = site.session ?: return site.problem
        return changeAgentActivity(
            SsActivityApi(session), action, args.argStr("id"),
            confirmed = args.argBool(USER_CONFIRMED_ARG) == true,
            ensureCurrent = { if (!isCurrent()) throw StaleSessionOperation() },
            show = { show(it) },
        )
    }

    private fun options(args: JsonObject) = AgentDocReader.Options(
        args.argStr("pages"), args.argStr("mode") ?: "auto", args.argInt("text_offset") ?: 0, args.argStr("query"),
    )

    /** 读一份文档：转成文字或页面图（见 [AgentDocReader]），图先攒着等循环来取。 */
    private suspend fun readDocument(document: AgentDocumentCache.Document, args: JsonObject): String {
        val doc = AgentDocReader.read(env.docBackend, document.name, document.bytes, options(args), ocr)
        images.emitImage(doc.images)
        return doc.text
    }

    private suspend fun readMaterial(args: JsonObject): String {
        val id = args.argInt("file_id")?.takeIf { it > 0 } ?: return ToolReply.missing("file_id")
        val document = documents.getOrLoad("zyxf:$id") {
            ZyxfApi.readBytes(id)?.let { (name, bytes) -> AgentDocumentCache.Document(name, bytes) }
        } ?: return ToolReply.failed("read_zyxf_file", "download_or_too_large")
        return readDocument(document, args)
    }

    private suspend fun readAttachment(args: JsonObject): String {
        val file = attachment(args)
        val document = file.document ?: return file.reply
        if (!AgentDocReader.canRead(document.name)) return "result: unsupported_type; file: ${document.name}"
        return readDocument(document, args)
    }

    private class Attachment(val document: AgentDocumentCache.Document?, val reply: String = "")

    /** 找到思源某个活动里的附件并取回内容。按问法记住：翻页、读完再存时不用重新登录和定位。 */
    private suspend fun attachment(args: JsonObject): Attachment {
        val ref = args.lmsRef()
        val file = args.argStr("file")
        var problem = ToolReply.failed("get_lms_activity.file", "download")
        val key = listOf("lms", ref.courseId, ref.course, ref.activityId, ref.activity, file).joinToString("\n") { it?.toString().orEmpty().trim() }
        val document = documents.getOrLoad(key) {
            val site = if (demo == null) campus.site(LoginType.LMS) else null
            val source = demo?.lms ?: site?.session?.let { AppLmsSource(it) }
            if (source == null) {
                problem = site?.problem.orEmpty()
                return@getOrLoad null
            }
            val hit = lms(source).findAttachment(ref, file)
            val upload = hit.upload
            if (upload == null) {
                problem = hit.reply
                return@getOrLoad null
            }
            source.uploadBytes(upload)?.let { AgentDocumentCache.Document(upload.name, it) }
        }
        return Attachment(document, problem)
    }

    /** 学辅资料或思源附件存进「下载」，并记进下载管理。 */
    private suspend fun saveFile(args: JsonObject): String {
        val saved = when (args.argStr("source")) {
            "zyxf" -> {
                val id = args.argInt("file_id")?.takeIf { it > 0 } ?: return ToolReply.missing("file_id")
                ZyxfApi.download(env.zyxfSaver, id)?.name
            }
            "lms" -> {
                val file = attachment(args)
                val document = file.document ?: return file.reply
                document.name.takeIf { env.saveDownload(it, document.bytes) != null }
            }
            else -> return ToolReply.badValue("source", "zyxf/lms")
        } ?: return ToolReply.failed("save_file", "download")
        return "ok: saved; file: $saved; where: 我的 → 下载管理" // l10n-ignore
    }
}
