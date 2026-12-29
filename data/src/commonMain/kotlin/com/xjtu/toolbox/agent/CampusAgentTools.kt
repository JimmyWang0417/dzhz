package com.xjtu.toolbox.agent

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.util.collapseWhitespace
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.campusmap.CampusMaps
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.emptyroom.CAMPUS_BUILDINGS
import com.xjtu.toolbox.emptyroom.EmptyRoomApi
import com.xjtu.toolbox.emptyroom.EmptyRoomDirectQuery
import com.xjtu.toolbox.emptyroom.EmptyRoomStore
import com.xjtu.toolbox.emptyroom.LiveRoomApi
import com.xjtu.toolbox.emptyroom.RoomInfo
import com.xjtu.toolbox.emptyroom.RoomStay
import com.xjtu.toolbox.emptyroom.RoomTimetable
import com.xjtu.toolbox.emptyroom.StudySeatHooks
import com.xjtu.toolbox.emptyroom.StudySeatRules
import com.xjtu.toolbox.emptyroom.StudySeatStore
import com.xjtu.toolbox.emptyroom.lastsUntil
import com.xjtu.toolbox.faculty.FacultyApi
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.CampusZoneId
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.toJavaTime
import com.xjtu.toolbox.util.toKx
import com.xjtu.toolbox.util.weekdayZh
import com.xjtu.toolbox.yellowpage.YellowPageSource
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 手机端与 serve 端共用的取数工具：时间与校历、课表、考试、空教室、黄页、教师检索。
 * 两端只差会话入口和数据源，由下面几个槽位接。
 */
abstract class CampusAgentTools(
    /** 记住的用户偏好（[AgentMemory]）。 */
    protected val memory: AgentMemory,
    /** 教师检索（公开站点）；测试可换成夹具。 */
    protected val faculty: FacultyApi,
    /** 演示账号的数据；非空时课表、校历、考试、空教室都从它取，不碰学校系统。 */
    protected val demo: DemoScheduleHost? = null,
) : AgentTools {
    protected abstract val sessionManager: SessionManager?

    /** 课表族 JSON 缓存。 */
    protected abstract val dataCache: ScheduleCacheStore
    protected abstract val customCourses: CustomCourseStore
    protected abstract val calendar: SchoolCalendarSource
    protected abstract fun yellowPage(): YellowPageSource

    /** 空教室的落盘缓存；null = 这一端不缓存。 */
    protected open val emptyRoomStore: EmptyRoomStore? get() = null

    /** 对话中的查询允许宿主处理短信验证；自动卡片和后台任务保持静默。 */
    protected open val allowInteractiveLogin: Boolean get() = false

    /** 空教室页的数据源偏好；没有这一屏的端走默认。 */
    protected open fun emptyRoomSourcePref(): String? = null

    /** 此刻位置（纬度、经度）；不能定位的端为 null。 */
    protected open suspend fun here(): Pair<Double, Double>? = null

    /** 学籍档案里的校区；没有时 null。 */
    protected open fun profileCampus(): String? = null

    /** 课表里的课对应的思源课程与待交作业；[asOf] 是待交数据的采集时刻。 */
    protected class LmsLinks(val asOf: String?, val of: (CourseItem) -> String?)

    /** 只读本机缓存（思源课程表、作业截止记录），不联网；这一端没有时为 null。 */
    protected open suspend fun lmsLinks(): LmsLinks? = null

    /** 一周的课按天分段，标出今天；法定假日停课、思源配对附在行尾。 */
    private fun StringBuilder.appendWeekCourses(
        weekCourses: List<CourseItem>,
        monday: LocalDate,
        today: LocalDate,
        holidays: Map<LocalDate, String>,
        lms: LmsLinks?,
    ) {
        var lastDay = 0
        weekCourses.forEach { c ->
            val day = monday.plusDays((c.dayOfWeek - 1).toLong())
            if (c.dayOfWeek != lastDay) {
                lastDay = c.dayOfWeek
                append("${weekdayZh(c.dayOfWeek)} $day" + (if (day == today) "（今天）" else "") + "\n") // l10n-ignore
            }
            append(agentCourseLine(c, XjtuTime.isSummerTime(day.monthValue)))
            if (!c.isUserCreated) holidays[day]?.let { append("｜停课（$it）") } // l10n-ignore
            lms?.of(c)?.let { append("｜$it") }
            append('\n')
        }
    }

    /** 创新港的楼在课表里写作「1-2050」、在楼栋表里是「1号巨构」：纯数字补成后者，其余原样。 */
    private fun roomBuildingKey(name: String): String = if (name.isNotEmpty() && name.all { it.isDigit() }) "${name}号巨构" else name // l10n-ignore

    /** 「；下学期 X 于 Y 开始」，校历拿不到时空串。 */
    protected suspend fun nextTermNote(today: LocalDate): String = runCatching {
        val day = today.toKx()
        (demo?.schoolCalendar ?: calendar).terms().filter { it.startDate > day }.minByOrNull { it.startDate }
            ?.let { "下学期 ${it.termName} ${it.startDate} 开始。" } // l10n-ignore
    }.getOrNull().orEmpty()

    /** 偏好里记的校区（键名含「校区」的那条）。 */
    protected fun preferredCampus(): String? =
        memory.all().firstOrNull { (k, _) -> "校区" in k }?.second?.takeIf { it.isNotBlank() } // l10n-ignore

    /** 系统日历里 [from] 起 [days] 天的日程，一条一行；这一端读不到时空串。 */
    protected open suspend fun systemCalendarNote(from: LocalDate, days: Int, termCode: String, startDate: LocalDate): String = ""

    /** 本轮工具执行产出的富控件（课表卡 / 教室卡 / 考试卡…）；一轮结束时由调用方 drain。 */
    protected val pendingWidgets = mutableListOf<AgentWidget>()

    override fun drainWidgets(): List<AgentWidget> = pendingWidgets.toList().also { pendingWidgets.clear() }

    /** 记住的用户偏好，拼进系统提示。 */
    override fun memoryBlock(): String = memory.promptBlock()

    /**
     * 最近一次 [ensureSite] 失败的原因。给 [loginHint] 用。
     *
     * 不让 ensureSite 返回 sealed，是为了保住 `ensureSite(X) ?: return ...` 这个已经用了几十处的调用形状。
     * 只读查询可能同一轮并行跑（见 AgentRunner.prefetchParallel），所以原因记在这次调用自己的格子里
     * （[AgentCallSink.state]）；没有格子（一个接一个跑）时才用工具集共用的这一份。
     */
    private var sharedSiteError: Throwable? = null

    protected suspend fun lastSiteError(): Throwable? {
        val sink = kotlinx.coroutines.currentCoroutineContext()[AgentCallSink] ?: return sharedSiteError
        return sink.state[SITE_ERROR] as? Throwable
    }

    private companion object SiteErrorKey {
        const val SITE_ERROR = "site_error"
    }

    private suspend fun setSiteError(error: Throwable?) {
        val sink = kotlinx.coroutines.currentCoroutineContext()[AgentCallSink]
        if (sink != null) sink.state[SITE_ERROR] = error else sharedSiteError = error
    }

    /** 当前节次的 0 基索引；不在上课时段返回 -1。 */
    protected fun currentPeriodIndex(): Int {
        val now = java.time.LocalDateTime.now(CampusZoneId)
        val isSummer = XjtuTime.isSummerTime(now.monthValue)
        val nowMinute = now.hour * 60 + now.minute
        val section = (1..11).firstOrNull { s ->
            val ct = XjtuTime.getClassTime(s, isSummer) ?: return@firstOrNull false
            nowMinute in (ct.start.hour * 60 + ct.start.minute)..(ct.end.hour * 60 + ct.end.minute)
        }
        return (section ?: 0) - 1
    }

    /**
     * 取一个已登录的子系统会话。
     *
     * 对话中的查询允许宿主处理短信验证；自动卡片和后台任务保持静默。
     */
    protected suspend fun ensureSite(type: LoginType): SiteSession? = try {
        setSiteError(null)
        sessionManager?.ensureSite(type, silent = !allowInteractiveLogin, userInitiated = allowInteractiveLogin)
    } catch (e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        setSiteError(e)
        null
    }

    /** 同 [ensureSite]，给不在 [LoginType] 里的站点（智慧教室等）用。 */
    protected suspend fun ensureSiteKey(siteKey: String): SiteSession? = try {
        setSiteError(null)
        sessionManager?.ensureSite(siteKey, silent = !allowInteractiveLogin, userInitiated = allowInteractiveLogin)
    } catch (e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        setSiteError(e)
        null
    }

    /** 模型常写"兴庆""创新港"，补成 [CAMPUS_BUILDINGS] 的键。 */
    protected fun normalizeCampus(campus: String?): String {
        val c = campus?.trim().orEmpty()
        if (c.isEmpty()) return "兴庆校区" // l10n-ignore
        if (c in CAMPUS_BUILDINGS) return c
        return CAMPUS_BUILDINGS.keys.firstOrNull { it.startsWith(c.removeSuffix("校区")) } ?: c // l10n-ignore
    }

    /**
     * 登录失败的结果：只给系统名和原因，写成字段。怎么跟用户说、让用户做什么由模型自己判断。
     *
     * 原因要分开写：被熔断、撞 MFA、单纯断网时，一律说「去登录」会把用户支去做一件解决不了问题的事。
     */
    protected suspend fun loginHint(type: LoginType): String = loginFailureReply(type, lastSiteError())

    /**
     * 查教师主页。
     *
     * 不需要任何登录——faculty.xjtu.edu.cn 是公开站点。
     *
     * 结果按精确同名优先重排：服务端的 `teacherName` 是模糊匹配且规则不可推断
     * （实测「刘」255 条、「刘进军」234 条，加字反而变多），直接取前几条经常
     * 给出的是别人。同名的按点击量排，通常是用户想找的那位。
     *
     * 只回文本字段，不回头像；联系方式照原样给出——这是学校公开发布的信息，
     * 不做二次加工也不猜哪个电话是私人的。
     */
    protected suspend fun findFaculty(name: String, college: String?, limit: Int): String {
        if (name.isBlank()) return ToolReply.missing("name")
        val n = limit.coerceIn(1, 8)
        val all = try {
            faculty.searchAll(
                query = com.xjtu.toolbox.faculty.FacultySearchQuery(name = name),
                limit = 60,
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            return ToolReply.failed("find_faculty", e.message)
        }
        val members = college?.takeIf { it.isNotBlank() }
            ?.let { c -> all.filter { it.collegeName.contains(c) }.ifEmpty { all } }
            ?: all
        if (members.isEmpty()) return ToolReply.empty("name: $name")

        val exact = members.filter { it.name == name }
        val picked = (if (exact.isNotEmpty()) exact else members)
            .sortedByDescending { it.clickTimes }
            .take(n)

        return buildString {
            if (exact.isEmpty()) {
                append("无同名，相近结果：\n") // l10n-ignore
            } else if (exact.size > 1) {
                append("有 ${exact.size} 位同名老师：\n") // l10n-ignore
            }
            picked.forEachIndexed { i, m ->
                if (i > 0) append("\n")
                append("【${m.name}】")
                listOfNotNull(
                    m.collegeName.takeIf { it.isNotBlank() },
                    m.proRank.takeIf { it.isNotBlank() },
                    m.tutorLabel.takeIf { it.isNotBlank() },
                ).takeIf { it.isNotEmpty() }?.let { append(" " + it.joinToString(" · ")) }
                append("\n")
                m.researchDirections.takeIf { it.isNotEmpty() }?.let {
                    append("研究方向：${it.joinToString("、")}\n") // l10n-ignore
                }
                m.officeLocation.takeIf { it.isNotBlank() }?.let { append("办公地点：$it\n") } // l10n-ignore
                m.email.takeIf { it.isNotBlank() }?.let { append("邮箱：$it\n") } // l10n-ignore
                listOfNotNull(
                    m.phone.takeIf { it.isNotBlank() },
                    m.mobilePhone.takeIf { it.isNotBlank() },
                    m.contact.takeIf { it.isNotBlank() },
                ).distinct().takeIf { it.isNotEmpty() }?.let {
                    append("电话：${it.joinToString(" / ")}\n") // l10n-ignore
                }
                m.homepageUrl.takeIf { it.isNotBlank() }?.let { append("主页：$it\n") } // l10n-ignore
                m.profile.takeIf { it.isNotBlank() }?.let {
                    append("简介：${it.collapseWhitespace().take(200)}\n") // l10n-ignore
                }
            }
        }.trim()
    }

    protected fun getCurrentTime(): String {
        val now = LocalDateTime.now(CampusZoneId)
        val today = now.toLocalDate()
        val isSummer = XjtuTime.isSummerTime(today.monthValue)
        val nowMinute = now.hour * 60 + now.minute

        val currentSection = (1..11).firstOrNull { s ->
            val ct = XjtuTime.getClassTime(s, isSummer) ?: return@firstOrNull false
            nowMinute in (ct.start.hour * 60 + ct.start.minute)..(ct.end.hour * 60 + ct.end.minute)
        }
        val nextSection = (1..11).firstOrNull { s ->
            val ct = XjtuTime.getClassTime(s, isSummer) ?: return@firstOrNull false
            ct.start.hour * 60 + ct.start.minute > nowMinute
        }

        val termCode = cachedTermCode()
        val termLabel = termCode?.let { code ->
            com.xjtu.toolbox.schedule.ScheduleTermStore.officialName(
                code,
                live = emptyMap(),
                disk = com.xjtu.toolbox.schedule.ScheduleTermStore.read(dataCache),
            )
        }
        val weekInfo = termCode?.let {
            cachedStartDate(it)?.let { sd ->
                val startStr = sd.toString()
                val daysSince = java.time.temporal.ChronoUnit.DAYS.between(sd, today).toInt()
                val w = com.xjtu.toolbox.schedule.TermWeeks.weekOf(sd.toKx(), today.toKx())
                // 含起始日与已过天数，便于推算"整学期"区间（如校园卡整学期账单天数）
                val maxWeek = demo?.schoolCalendar?.currentTerm?.totalWeeks ?: 25
                if (w in 1..maxWeek) "第${w}周（起始 $startStr，开学至今 $daysSince 天）" else null // l10n-ignore
            }
        }
        val weekend = today.dayOfWeek.value >= 6
        val weekKnown = termCode != null && cachedStartDate(termCode) != null
        val outOfTerm = weekKnown && weekInfo == null

        return buildString {
            append("当前：${now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}，${weekdayZh(today.dayOfWeek.value)}") // l10n-ignore
            if (termCode != null) {
                append("，学期 $termCode") // l10n-ignore
                termLabel?.takeIf { it != termCode }?.let { append("（$it）") }
            }
            weekInfo?.let { append("，$it") }
            if (outOfTerm) append("，不在教学周内") // l10n-ignore
            // 作息表上的节次，不代表本人这节有课
            when {
                outOfTerm || weekend -> {}
                currentSection != null -> append("，作息：第${currentSection}节（${XjtuTime.getClassStartStr(currentSection, isSummer)} 开始）") // l10n-ignore
                nextSection != null -> append("，作息：课间，下一节第${nextSection}节 ${XjtuTime.getClassStartStr(nextSection, isSummer)}") // l10n-ignore
                else -> append("，作息：今天各节已结束") // l10n-ignore
            }
            // 今天适用的作息表：用户问「第 9 节几点」时不必再猜冬季还是夏季
            append("\n作息（${if (isSummer) "夏季，5–9 月" else "冬季，10–4 月"}）：") // l10n-ignore
            append((1..11).mapNotNull { s ->
                XjtuTime.getClassTime(s, isSummer)?.let { "$s ${it.start}–${it.end}" }
            }.joinToString("｜"))
        }
    }

    /**
     * 本学期，和日程页、首页、小组件认同一个键（[ScheduleCache.readCurrentTerm]）。
     * 以前取学期列表的第一个：教务把下学期挂出来以后它就排在最前，屁岱的日程写进了
     * 日程页压根不显示的学期。
     */
    protected fun cachedTermCode(): String? = ScheduleCache.readCurrentTerm(dataCache)

    protected fun cachedStartDate(term: String): LocalDate? = ScheduleCache.readStartDate(dataCache, term)?.toJavaTime()

    protected suspend fun getSchoolCalendar(term: String?): String {
        return try {
            val terms = (demo?.schoolCalendar ?: calendar).terms()
            if (terms.isEmpty()) return ToolReply.empty("school_calendar")
            val today = com.xjtu.toolbox.util.todayOnCampus()
            val selected = if (term.isNullOrBlank()) {
                if (demo != null) {
                    terms[com.xjtu.toolbox.calendar.defaultTermIndex(terms, today)]
                } else {
                    terms.firstOrNull { today in it.startDate..it.endDate }
                        ?: terms.lastOrNull { it.startDate <= today }
                        ?: terms.last()
                }
            } else {
                terms.firstOrNull {
                    it.id.contains(term, ignoreCase = true) ||
                        it.termName.contains(term, ignoreCase = true) ||
                        it.yearName.contains(term, ignoreCase = true)
                } ?: return ToolReply.notFound("term", term, terms.takeLast(6).map { it.termName })
            }
            val week = selected.currentWeek(today)
            buildString {
                append("${selected.termName}校历：\n") // l10n-ignore
                append("• 学期：${selected.startDate} 至 ${selected.endDate}，共${selected.totalWeeks}周") // l10n-ignore
                if (week > 0) append("；今天是第${week}周") // l10n-ignore
                else if (term.isNullOrBlank()) {
                    append("；今天（$today）不在学期内") // l10n-ignore
                    terms.filter { it.startDate > today }.minByOrNull { it.startDate }
                        ?.let { append("；下学期 ${it.termName} ${it.startDate} 开始") } // l10n-ignore
                }
                append("\n")
                if (selected.events.isEmpty()) {
                    append("重要事件：无") // l10n-ignore
                } else {
                    append("重要事件：\n") // l10n-ignore
                    selected.events.forEach { event ->
                        append("• ${event.name}：${event.startDate}")
                        if (event.endDate != event.startDate) append(" 至 ${event.endDate}") // l10n-ignore
                        if (event.days > 0) append("（${event.days}天）") // l10n-ignore
                        if (event.remark.isNotBlank()) append("；${event.remark}")
                        append("\n")
                    }
                }
            }.trimEnd()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolReply.failed("get_calendar", e.message)
        }
    }

    protected suspend fun searchYellowPage(query: String?, category: String?, limit: Int): String {
        return try {
            val data = yellowPage().getData()
            val categoryId = category?.takeIf { it.isNotBlank() }?.let { name ->
                data.categories.firstOrNull {
                    it.name == name || it.name.contains(name) || name.contains(it.name)
                }?.id ?: return ToolReply.notFound("category", name, data.categories.map { it.name })
            }
            val keyword = query.orEmpty().trim()
            val result = data.departments.asSequence()
                .filter { categoryId == null || it.categoryId == categoryId }
                .filter {
                    keyword.isBlank() ||
                        it.name.contains(keyword, ignoreCase = true) ||
                        it.phone.contains(keyword, ignoreCase = true)
                }
                .take(limit.coerceIn(1, 20))
                .toList()
            if (result.isEmpty()) return ToolReply.empty("yellow_page")
            buildString {
                append("校园黄页") // l10n-ignore
                if (data.updateTime.isNotBlank()) append("（更新于${data.updateTime}）") // l10n-ignore
                append("：\n")
                result.forEach { department ->
                    val categoryName = data.categories.firstOrNull { it.id == department.categoryId }?.name
                    append("${department.name}｜${department.phone}")
                    categoryName?.let { append("｜$it") }
                    append("\n")
                }
                if (result.size == limit.coerceIn(1, 20)) append("（已按 limit 截断）") // l10n-ignore
            }.trimEnd()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("search_yellow_page", e.message)
        }
    }

    /**
     * 确保课表（学期 / 课程 / 起始日）就绪：缓存缺失时**直接在线拉取并写缓存**，
     * 而不是让用户「先去打开课表页同步」。需教务系统登录。返回 null 表示就绪，否则为错误提示。
     */
    /**
     * 确保某学期（[targetTerm] 为空则当前学期）的课表 + 起始日就绪：缺失则在线拉取并写缓存。
     * 返回 null 表示就绪，否则为错误提示。
     */
    protected suspend fun ensureScheduleLoaded(targetTerm: String? = null): String? {
        val term = targetTerm?.takeIf { it.isNotBlank() }
        if (ScheduleCache.isReady(dataCache, term)) return null

        if (demo != null) {
            val source = checkNotNull(demo.session.source)
            if (term == null || term !in source.termList()) return ToolReply.notFound("term", term.orEmpty())
            ScheduleCache.writeRawCourses(dataCache, term, source.schedule(term).courses)
            ScheduleCache.writeStartDate(dataCache, term, source.termStartDate(term), source.termWeeksOf(term) ?: 0)
            return null
        }
        val site = ensureSite(LoginType.JWXT)
            ?: return ToolReply.noCache(ToolReply.loginFailed("教务系统", "unreachable")) // l10n-ignore
        return try {
            com.xjtu.toolbox.schedule.ScheduleSourceRouter.ensureCached(
                dataCache, JwxtScheduleApi(site), sessionManager, term,
            )
            null
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("get_schedule", e.message)
        }
    }

    protected suspend fun getSchedule(dateStr: String?, term: String? = null): String {
        val requested = term?.takeIf { it.isNotBlank() }
        ensureScheduleLoaded(requested)?.let { return it }

        // 单次读取学期代码，避免重复打开缓存文件
        val currentTerm = cachedTermCode() ?: return ToolReply.failed("get_schedule", "no_term_code")
        val termCode = requested ?: currentTerm
        val isHistorical = termCode != currentTerm

        val cachedCourses = ScheduleCache.readCourses(dataCache, termCode, rememberCourseNames = demo == null)
            ?: return ToolReply.failed("get_schedule", "bad_cache")
        // 合并该学期用户手动添加的日程（历史学期同样按该学期读取）
        val customCourses = runCatching {
            customCourses
                .getByTerm(demo?.login?.accountId ?: com.xjtu.toolbox.account.AccountContext.activeAccountId.orEmpty(), termCode)
                .map { it.toCourseItem() }
        }.getOrDefault(emptyList())
        val courses = cachedCourses + customCourses
        val changeNote = if (demo == null) scheduleChangeNote(termCode, courses) else null

        // 指定历史学期且未指定日期：给整学期总览（"本周"对历史学期无意义）
        if (isHistorical && dateStr == null) {
            if (courses.isEmpty()) return "${termCode}学期没有课程记录。" // l10n-ignore
            pendingWidgets.emitWidget(ScheduleWidget(DataStrings.current.agentWidgetScheduleTerm(termCode), courses))
            return buildString {
                // 一门课一周上几次、临时换过教室，都会是好几条；"共几门"按课程数，不按条数
                val courseCount = courses.map { it.courseCode.ifBlank { it.courseName } }.distinct().size
                append("${termCode}学期课表（共${courseCount}门，含手动添加${customCourses.size}）：\n") // l10n-ignore
                // 历史学期跨冬夏两套作息，只给节次不给钟点
                courses.sortedWith(compareBy({ it.dayOfWeek }, { it.startSection })).forEach {
                    append("${it.courseName}｜${weekdayZh(it.dayOfWeek)} ${it.startSection}–${it.endSection}节｜${agentWeekRange(it).trim()}｜${it.location}\n") // l10n-ignore
                }
            }.withAgentChangeNote(changeNote)
        }

        val startDate = runCatching {
            cachedStartDate(termCode)
        }.getOrNull() ?: return ToolReply.failed("get_schedule", "no_term_start_date")

        val holidays = runCatching {
            if (demo != null) demo.holidays.peekCached(dataCache)
            else com.xjtu.toolbox.schedule.HolidayApi.getHolidayDates(dataCache)
        }
            .getOrDefault(emptyMap())
            .mapKeys { it.key.toJavaTime() }

        if (dateStr != null) {
            val targetDate = runCatching { LocalDate.parse(dateStr) }.getOrElse { return ToolReply.badFormat("date", "yyyy-MM-dd") }
            val weekNum = com.xjtu.toolbox.schedule.TermWeeks.weekOf(startDate.toKx(), targetDate.toKx())
            val targetSummer = XjtuTime.isSummerTime(targetDate.monthValue)
            val dayCourses = courses.filter { it.dayOfWeek == targetDate.dayOfWeek.value && it.isInWeek(weekNum) }
                .sortedBy { it.clockMinutes(targetSummer).first }
            val holiday = holidays[targetDate]
            val calendarNote = systemCalendarNote(targetDate, 1, termCode, startDate)
            if (dayCourses.isEmpty()) {
                return "${targetDate} 第${weekNum}周${weekdayZh(targetDate.dayOfWeek.value)}｜无课" + // l10n-ignore
                    (holiday?.let { "｜法定假日 $it" } ?: "") + calendarNote.ifNotEmpty { "\n$it" } // l10n-ignore
            }
            pendingWidgets.emitWidget(ScheduleWidget(DataStrings.current.agentWidgetScheduleDay(targetDate, weekNum, weekdayZh(targetDate.dayOfWeek.value)), dayCourses))
            return buildString {
                append("${targetDate} 第${weekNum}周${weekdayZh(targetDate.dayOfWeek.value)}") // l10n-ignore
                holiday?.let { h ->
                    append("｜法定假日 $h") // l10n-ignore
                    if (dayCourses.any { !it.isUserCreated }) append("，教务课程停课，自建日程照常") // l10n-ignore
                }
                append("\n")
                val lms = if (isHistorical) null else lmsLinks()
                lms?.asOf?.let { append("lms_due_as_of: $it\n") }
                dayCourses.forEach { c ->
                    append(agentCourseLine(c, targetSummer, withTeacher = true))
                    lms?.of(c)?.let { append("｜$it") }
                    append('\n')
                }
                append(calendarNote)
            }.withAgentChangeNote(changeNote)
        } else {
            val today = LocalDate.now(CampusZoneId)
            val weekNum = com.xjtu.toolbox.schedule.TermWeeks.weekOf(startDate.toKx(), today.toKx())
            if (weekNum <= 0) return "今天（$today）不在学期 $termCode 的教学周内。" + nextTermNote(today) // l10n-ignore
            // 每门课按它那天的日期算作息，跨月那周也不会错
            val monday = com.xjtu.toolbox.schedule.TermWeeks.dateOf(startDate.toKx(), weekNum, 1).toJavaTime()
            val weekCourses = courses.filter { it.isInWeek(weekNum) }
                .sortedWith(compareBy({ it.dayOfWeek }, {
                    it.clockMinutes(XjtuTime.isSummerTime(monday.plusDays((it.dayOfWeek - 1).toLong()).monthValue)).first
                }))
            val calendarNote = systemCalendarNote(monday, 7, termCode, startDate)
            if (weekCourses.isEmpty()) return "第${weekNum}周没有课。" + calendarNote.ifNotEmpty { "\n$it" } // l10n-ignore
            pendingWidgets.emitWidget(ScheduleWidget(DataStrings.current.agentWidgetScheduleWeek(weekNum), weekCourses))
            val lms = lmsLinks()
            return buildString {
                append("第${weekNum}周（${monday} 至 ${monday.plusDays(6)}，今天 $today ${weekdayZh(today.dayOfWeek.value)}）：\n") // l10n-ignore
                lms?.asOf?.let { append("lms_due_as_of: $it\n") }
                appendWeekCourses(weekCourses, monday, today, holidays, lms)
                append(calendarNote)
            }.withAgentChangeNote(changeNote)
        }
    }

    /**
     * 教务的调停课记录（课表已按它合并过），只提这次列出的课相关的；报太多反而像凑数，
     * 取最后 3 条（记录按申请时间排）。
     */
    protected fun scheduleChangeNote(termCode: String, courses: List<CourseItem>): String? {
        val codes = courses.map { it.courseCode }.toSet()
        val relevant = com.xjtu.toolbox.schedule.ScheduleSourceRouter.changeEvents(termCode)
            .filter { it.courseCode.isBlank() || it.courseCode in codes }
            .takeLast(3)
        if (relevant.isEmpty()) return null
        return "调课记录：" + relevant.joinToString("；") { "${it.courseName}${it.describe()}" } // l10n-ignore
    }

    /** 考试按日期排，分未考、已考（今天的考完结束时刻才算已考）、日期认不出。 */
    private fun examScheduleText(exams: List<com.xjtu.toolbox.schedule.ExamItem>): String {
        val cd = com.xjtu.toolbox.schedule.ExamCountdown
        val now = com.xjtu.toolbox.util.nowOnCampus()
        val groups = exams.sortedWith(compareBy({ cd.parseDate(it.examDate) ?: kotlinx.datetime.LocalDate(9999, 1, 1) }, { it.examTime }))
            .groupBy { e ->
                when (cd.phaseOf(e, now)) {
                    com.xjtu.toolbox.schedule.ExamCountdown.ExamPhase.ENDED -> "已考" // l10n-ignore
                    com.xjtu.toolbox.schedule.ExamCountdown.ExamPhase.UNDATED -> "日期不明" // l10n-ignore
                    else -> "未考" // l10n-ignore
                }
            }
        return buildString {
            append("考试安排（${exams.size}场，今天 ${now.date}）\n") // l10n-ignore
            listOf("未考", "已考", "日期不明").forEach { g -> // l10n-ignore
                val list = groups[g] ?: return@forEach
                append("$g（${list.size}）：\n")
                list.forEach { e -> append("${e.courseName}｜${e.examDate} ${e.examTime}｜${e.location}｜座位 ${e.seatNumber.ifBlank { "待定" }}\n") } // l10n-ignore
            }
        }
    }

    protected suspend fun getExamSchedule(): String {
        return try {
            val source = demo?.session?.source ?: JwxtScheduleApi(
                ensureSite(LoginType.JWXT) ?: return loginHint(LoginType.JWXT),
            )
            val exams = source.examSchedule()
            if (exams.isEmpty()) return ToolReply.empty("exams")
            pendingWidgets.emitWidget(ExamWidget(exams))
            val text = examScheduleText(exams)
            dataCache.writeJson("agent_exam", text)
            text
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            agentStaleFallback(dataCache, "agent_exam", ToolReply.failed("get_exam_schedule", e.message))
        }
    }

    protected suspend fun getEmptyRooms(
        campus: String?, building: String?, section: Int?, date: String?, view: String = "auto",
        sections: List<Int> = emptyList(), minimum: Int = 1, from: String? = null, until: Int? = null,
    ): String {
        val result = RoomAgentQueries(
            timetable = { campusKey, buildings, day, direct -> roomTimetable(campusKey, buildings, day, direct) },
            liveSnapshot = { campusKey ->
                demo?.emptyRooms?.liveSnapshot(campusKey, false)
                    ?: ensureSiteKey(com.xjtu.toolbox.auth.JsSession.SITE_KEY)?.let {
                        LiveRoomApi(it, emptyRoomStore).fetchCampus(campusKey)
                    }
            },
            liveUnavailable = { lastSiteError()?.javaClass?.simpleName ?: "未登录" }, // l10n-ignore
            here = ::here, preferredCampus = ::preferredCampus, profileCampus = ::profileCampus,
            sourcePref = emptyRoomSourcePref(),
            mySeatLine = ::mySeatLine,
            reasonOf = { com.xjtu.toolbox.error.FriendlyError.of(it, DataStrings.current.agentErrorActionQuery) },
        ).runQuery(campus, building, section, date, view, sections, minimum, from, until = until)
        result.widget?.let { pendingWidgets.emitWidget(it) }
        return result.text
    }

    /** 某天这些楼的课表：先 CDN，拿不到直连教务（用户选了直查就直接直连）。 */
    private suspend fun roomTimetable(
        campus: String,
        buildings: Set<String>,
        date: String,
        preferDirect: Boolean = emptyRoomSourcePref() == "direct",
    ): RoomTimetable =
        demo?.let { RoomTimetable(it.emptyRooms.rooms(campus, buildings, date, false, false) { _, _ -> }, false) }
            ?: com.xjtu.toolbox.emptyroom.queryRoomTimetable(
                campus, buildings, date, EmptyRoomApi(emptyRoomStore), preferDirect = preferDirect,
            ) {
                val directClient = ensureSite(LoginType.JWXT)?.client ?: error("教务登录失败") // l10n-ignore
                EmptyRoomDirectQuery(directClient, emptyRoomStore)
            }

    /** 「我坐这儿」记在哪个账号名下；演示账号单独一份。 */
    protected val seatAccount: String? get() = if (demo != null) demo.login.accountId else com.xjtu.toolbox.account.AccountContext.activeAccountId

    private fun mySeatLine(): String =
        StudySeatStore.current(seatAccount)?.let { "my_seat: ${it.room}（${stayText(it.stay)}）\n" }.orEmpty()

    private fun stayText(stay: RoomStay) = roomStayText(stay)

    /** 按教室名在今天的课表里找这一间；找不到时 [reply] 是给模型的原因。 */
    private class RoomLookup(val room: RoomInfo? = null, val reply: String = "")

    private suspend fun lookUpRoom(name: String, campus: String?): RoomLookup {
        // 「主楼A403」「主楼A-403教室」都认
        fun key(s: String) = s.filterNot { it == '-' || it == '－' || it.isWhitespace() }.removeSuffix("教室").lowercase() // l10n-ignore
        val wanted = key(name)
        val given = campus?.trim()?.takeIf { it.isNotEmpty() }?.let(::normalizeCampus)
        val exact = roomBuildingKey(CampusMaps.buildingOf(name))
        val places = CAMPUS_BUILDINGS.filterKeys { given == null || it == given }
            .flatMap { (c, buildings) -> buildings.map { c to it } }
        val (roomCampus, building) = places.firstOrNull { it.second == exact }
            ?: places.filter { wanted.startsWith(key(it.second)) }.maxByOrNull { it.second.length }
            ?: return RoomLookup(reply = ToolReply.notFound("building", exact))
        val day = nowOnCampus().date
        val rooms = try {
            roomTimetable(roomCampus, setOf(building), day.toString()).rooms
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return RoomLookup(reply = ToolReply.failed("get_empty_rooms", "课表查询失败：${e.message}")) // l10n-ignore
        }
        // 查的时候正好过了零点：手上是昨天的课表，不能拿来算今天
        if (nowOnCampus().date != day) return RoomLookup(reply = ToolReply.failed("get_empty_rooms", "date_changed"))
        val room = rooms.firstOrNull { key(it.name) == wanted }
            ?: return RoomLookup(reply = ToolReply.notFound("room", name, rooms.map { it.name }.take(20)))
        return RoomLookup(room)
    }

    /** 只问一间：今天能坐到几点。正在上课的也照实说。 */
    protected suspend fun roomStayReply(name: String, campus: String?, until: Int? = null): String {
        val found = lookUpRoom(name, campus)
        val room = found.room ?: return mySeatLine() + found.reply
        val now = nowOnCampus()
        pendingWidgets.emitWidget(RoomWidget("${room.name} ${now.date}", listOf(room), currentPeriodIndex(), display = WidgetDisplay(view = "slots")))
        val free = room.status.mapIndexedNotNull { i, s -> if (s == 0) i + 1 else null }
        val stay = RoomStay.of(room.status, now)
        val asked = until?.let { "｜${if (stay.lastsUntil(it)) "能" else "不能"}一直坐到 ${minuteOfDayText(it)}" }.orEmpty() // l10n-ignore
        return mySeatLine() + "${room.name}｜${room.size} 座｜今天空闲节次 ${free.joinToString(",").ifEmpty { "无" }}｜${stayText(stay)}$asked" // l10n-ignore
    }

    /** 记下 / 取消「我坐这儿」。要用户先点头，见 [AgentTools.approvalFor]。 */
    protected suspend fun writeStudySeat(action: AgentSeatAction, name: String?, campus: String?): String {
        // 查课表要等网络，期间切了账号就不能写到新账号名下
        val account = seatAccount
        if (action == AgentSeatAction.CLEAR) {
            val seat = StudySeatStore.clear(account) ?: return ToolReply.empty("my_seat")
            return "ok: cleared; room: ${seat.room}"
        }
        if (name.isNullOrBlank()) return ToolReply.missing("room")
        val found = lookUpRoom(name, campus)
        val room = found.room ?: return found.reply
        if (seatAccount != account) return ToolReply.failed("study_seat", "account_changed")
        val canRemind = demo == null && StudySeatHooks.canRemind()
        val seat = StudySeatRules.mark(room.name, room.status, nowOnCampus(), remind = canRemind)
            ?: return ToolReply.failed("study_seat", "按课表 ${room.name} 这会儿有课") // l10n-ignore
        StudySeatStore.mark(seat, account)
        val reminder = when {
            seat.untilMinute == null -> "none"
            seat.reminded -> "none（离上课不到 ${StudySeatRules.LEAD_MIN} 分钟）" // l10n-ignore
            canRemind -> minuteOfDayText(seat.untilMinute!! - StudySeatRules.LEAD_MIN)
            else -> "unavailable（这台设备发不了提醒或没给通知权限）" // l10n-ignore
        }
        return "ok: marked; room: ${seat.room}; ${stayText(seat.stay)}; reminder: $reminder"
    }
}

internal inline fun String.ifNotEmpty(block: (String) -> String): String = if (isEmpty()) "" else block(this)

/** 站点登录失败的原因写成给模型看的状态行；[e] 为 null 是没登录。 */
fun loginFailureReply(type: LoginType, e: Throwable?): String = when (e) {
    is com.xjtu.toolbox.auth.MfaRequiredException ->
        ToolReply.loginFailed(type.label, "sms_verification_required_in_app")
    is com.xjtu.toolbox.auth.MfaCancelledException ->
        ToolReply.loginFailed(type.label, "sms_verification_cancelled")
    is com.xjtu.toolbox.auth.CasGate.ThrottledException ->
        ToolReply.loginFailed(type.label, "cas_throttled", e.message)
    is com.xjtu.toolbox.auth.PasswordInvalidatedException ->
        ToolReply.loginFailed(type.label, "cas_password_invalid; auto_login: off")
    is com.xjtu.toolbox.auth.LoginCooldownException ->
        ToolReply.loginFailed(type.label, "cooldown; retry_after_s: ${e.retryAfterSeconds}")
    is com.xjtu.toolbox.auth.AuthExpiredException ->
        ToolReply.loginFailed(type.label, "no_saved_credentials")
    null -> ToolReply.notLoggedIn(type.label)
    else -> ToolReply.loginFailed(type.label, "connection", e.message?.take(60))
}
