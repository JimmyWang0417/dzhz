package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.lms.*
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject

/** 模型指名的思源课程与活动：id 优先，名称模糊。 */
class LmsRef(val course: String?, val courseId: Int?, val activity: String?, val activityId: Int?)

fun JsonObject.lmsRef() = LmsRef(argStr("course"), argInt("course_id"), argStr("activity"), argInt("activity_id"))

sealed interface LmsCourseHit {
    class Ok(val course: com.xjtu.toolbox.lms.LmsCourseSummary, val note: String?) : LmsCourseHit
    class Error(val reply: String) : LmsCourseHit
}

sealed interface LmsActivityHit {
    class Ok(val activity: com.xjtu.toolbox.lms.LmsActivity) : LmsActivityHit
    class Error(val reply: String) : LmsActivityHit
}

/** Read course, outline, deadline and activity data without acknowledging messages or opening files. */
class LmsAgentQueries(
    private val source: LmsSource,
    private val cache: ScheduleCacheStore?,
    private val storedDues: () -> List<LmsDue>,
    private val includeLinks: Boolean = false,
    private val plainText: suspend (String) -> String = source::htmlToPlainText,
    private val errorDetail: (Exception) -> String? = { null },
    private val readAttachment: (suspend (name: String, bytes: ByteArray, args: JsonObject) -> Pair<String, List<String>>)? = null,
) {
    private val link = Regex("""(?:https?:)?//[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val LMS_PER_TYPE = 15

    private suspend fun ensureOwner() {
        currentCoroutineContext().ensureActive()
        checkSessionGuard()
    }

    private fun propagate(e: Throwable) {
        if (e is CancellationException || e is SessionExpiredFailure || e is AccountSwitchedFailure) throw e
    }

    suspend fun query(name: String, args: JsonObject): ScheduleAgentResult {
        ensureOwner()
        val ref = args.lmsRef()
        var widget: AgentWidget? = null
        val reply = when (name) {
            "get_lms_activity" -> {
                val file = args.argStr("file")
                if (!file.isNullOrBlank()) {
                    val reader = readAttachment ?: throw IllegalArgumentException("file reading unavailable")
                    readLmsAttachment(ref, file, args, reader)
                } else {
                    getLmsActivityDetail(ref) { widget = it }
                }
            }
            "get_lms" -> when {
                args.argStr("scope") == "assignments" -> getLmsAssignments()
                ref.course.isNullOrBlank() && (ref.courseId ?: 0) <= 0 -> getLmsCourses()
                else -> getLmsActivities(ref)
            }
            else -> error("Unknown course query")
        }
        ensureOwner()
        return ScheduleAgentResult(if (includeLinks) reply else link.replace(reply, "[链接已省略]"), widget)
    }

    private suspend fun readLmsAttachment(
        ref: LmsRef,
        file: String,
        args: JsonObject,
        reader: suspend (name: String, bytes: ByteArray, args: JsonObject) -> Pair<String, List<String>>,
    ): String = try {
        ensureOwner()
        val c = when (val hit = findLmsCourse(source, ref)) {
            is LmsCourseHit.Ok -> hit.course
            is LmsCourseHit.Error -> return hit.reply
        }
        val brief = when (val hit = findLmsActivity(source, c, ref)) {
            is LmsActivityHit.Ok -> hit.activity
            is LmsActivityHit.Error -> return hit.reply
        }
        ensureOwner()
        val detail = if (brief.type == LmsActivityType.EXAM) brief else source.activityDetail(brief.id, brief)
        ensureOwner()
        val uploads = (detail.uploads + detail.submissionList?.list.orEmpty().flatMap { it.uploads })
            .distinctBy { Triple(it.id, it.name, it.downloadUrl) }
        val key = file.trim()
        val exact = uploads.filter { it.id.toString() == key || it.name.equals(key, ignoreCase = true) }
        val matches = exact.ifEmpty { uploads.filter { it.name.contains(key, ignoreCase = true) } }
        if (matches.size > 1) {
            return "result: ambiguous_file; matches: ${matches.joinToString("; ") { "${it.name} (file=${it.id})" }}"
        }
        val upload = matches.singleOrNull()
            ?: return ToolReply.notFound("file", key, uploads.map { it.name })
        val bytes = source.uploadBytes(upload)
            ?: return ToolReply.failed("get_lms_activity", "download_or_too_large")
        ensureOwner()
        val (text, images) = reader(upload.name, bytes, args)
        if (images.isNotEmpty()) currentCoroutineContext()[AgentCallSink]?.images?.addAll(images)
        text
    } catch (e: Exception) {
        propagate(e)
        ToolReply.failed("get_lms_activity", errorDetail(e))
    }

    /** 课程列表拿到手顺便落盘，日程里配思源课时读的就是这份。 */
    private suspend fun lmsCourses(source: LmsSource): List<LmsCourseSummary> =
        source.myCourses().also { courses ->
            // 请求失败也会得到空表（见 LmsApi.getMyCourses），空表不覆盖缓存
            ensureOwner()
            if (courses.isNotEmpty()) cache?.let { store ->
                runCatching { StoreLmsCache(store).writeCourses(courses) }.onFailure(::propagate)
            }
        }

    suspend fun findLmsCourse(source: LmsSource, ref: LmsRef): LmsCourseHit {
        if (ref.course.isNullOrBlank() && (ref.courseId ?: 0) <= 0) return LmsCourseHit.Error(ToolReply.missing("course"))
        return when (val m = matchLmsCourse(lmsCourses(source), ref.course, ref.courseId)) {
            is LmsCourseMatch.Found -> LmsCourseHit.Ok(
                m.course,
                m.others.takeIf { it.isNotEmpty() }?.let { o -> "same_name_older: " + o.joinToString("; ") { "${it.semesterLabel} id ${it.id}" } },
            )
            is LmsCourseMatch.Ambiguous ->
                LmsCourseHit.Error("error: ambiguous_course; matches: " + m.candidates.joinToString("; ") { it.agentLabel() })
            LmsCourseMatch.NotFound ->
                LmsCourseHit.Error(ToolReply.notFound("course", ref.courseId?.takeIf { it > 0 }?.toString() ?: ref.course.orEmpty()))
        }
    }

    /** 活动：id 优先（测试的 id 为负，与页面一致）；名称完全相同优先，其次互相包含，仍不止一个时返回候选。 */
    suspend fun findLmsActivity(
        source: LmsSource,
        course: LmsCourseSummary,
        ref: LmsRef,
    ): LmsActivityHit {
        ensureOwner()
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
    private class LmsDueView(val pending: List<LmsTodo>?, val stored: List<LmsDue>)

    private suspend fun lmsDueView(source: LmsSource): LmsDueView = LmsDueView(
        pending = source.todos(),
        stored = storedDues(),
    )

    /**
     * 交没交：在待办里就是没交；不在待办、截止还没到就是交了；截止已过看盘上记录，没有就不说。
     * 测试和作业编号各自独立，按（课、类型、编号）对；测试换成页面用的负数编号（[lmsExamActivityId]）。
     */
    private fun LmsDueView.submitted(a: LmsActivity, courseId: Int): Boolean? {
        val exam = a.type == LmsActivityType.EXAM
        if (a.type != LmsActivityType.HOMEWORK && !exam) return null
        val todos = pending ?: return null
        if (todos.any { it.courseId == courseId && lmsTodoActivityId(it) == a.id }) return false
        val due = a.dueRaw()?.let { lmsInstant(it) } ?: return null
        if (due > kotlin.time.Clock.System.now()) return true
        return stored.firstOrNull { it.courseId == courseId && it.exam == exam && lmsDueActivityId(it) == a.id }?.submitted
    }

    private fun lmsTodoActivityId(t: LmsTodo): Int? = when (t.type) {
        LmsActivityType.EXAM.value -> lmsExamActivityId(t.id)
        LmsActivityType.HOMEWORK.value -> t.id
        else -> null
    }

    private fun lmsDueActivityId(d: LmsDue): Int =
        if (d.exam) lmsExamActivityId(d.activityId) else d.activityId

    private suspend fun getLmsCourses(): String {
        return try {
            val courses = lmsCourses(source)
            if (courses.isEmpty()) return ToolReply.empty("lms_courses")
            val today = com.xjtu.toolbox.util.todayOnCampus()
            val current = currentLmsSemester(today)
            val terms = lmsTerms(courses)
            buildString {
                append("思源学堂课程（${courses.size} 门，${terms.size} 个学期）｜今天 $today｜当前学期 $current")
                if (terms.none { it.label == current }) append("（没有这学期的课）")
                append('\n')
                terms.forEach { t ->
                    append("【${t.label}")
                    if (t.label == current) append("｜当前")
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
        } catch (e: Exception) {
            propagate(e)
            ToolReply.failed("get_lms.courses", errorDetail(e))
        }
    }

    private suspend fun getLmsActivities(ref: LmsRef): String {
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
                        .onFailure(::propagate)
                        .getOrElse { LmsDueView(null, emptyList()) }
                }
                source.courseOutline(course.id) to due.await()
            }
            val acts = outline.activities
            if (acts.isEmpty()) return ToolReply.empty("lms_activities; course: ${course.agentLabel()}")
            buildString {
                c.note?.let { append(it).append('\n') }
                append("${course.agentLabel()} 活动（${acts.size} 项，时间为北京时间）：\n")
                acts.groupBy { it.type }.forEach { (t, list) ->
                    append("【${agentLmsTypeName(t)}")
                    if (list.size > LMS_PER_TYPE) append("｜shown: $LMS_PER_TYPE/${list.size}")
                    append("】\n")
                    list.take(LMS_PER_TYPE).forEach { a ->
                        append("• ${a.title}（id ${a.id}）")
                        a.agentTimeText().takeIf { it.isNotEmpty() }?.let { append("｜$it") }
                        (outline.homeworkSubmitted[a.id] ?: due.submitted(a, course.id))?.let { append(if (it) "｜已交" else "｜未交") }
                        append("\n")
                    }
                }
            }.trimEnd()
        } catch (e: Exception) {
            propagate(e)
            ToolReply.failed("get_lms.activities", errorDetail(e))
        }
    }

    /**
     * 作业与测试汇总：没交的取学校待办（一次请求，只含没交的）；最近交过、截止过的取盘上记录。
     * 本端不支持待办时，只扫当前学期的课。
     */
    private suspend fun getLmsAssignments(): String {
        return try {
            val view = lmsDueView(source)
            val pending = view.pending ?: return lmsAssignmentsByScan(source)
            val now = kotlin.time.Clock.System.now()
            val shown = pending.filter { it.type == LmsActivityType.HOMEWORK.value || it.type == LmsActivityType.EXAM.value }
                .sortedBy { it.endTime?.let { lmsInstant(it) } ?: kotlin.time.Instant.DISTANT_FUTURE }
            val pendingKeys = shown.map { it.courseId to lmsTodoActivityId(it) }.toSet()
            val recent = view.stored.filter { it.courseId to lmsDueActivityId(it) !in pendingKeys }
                .filter { it.submitted || lmsInstant(it.deadline)?.let { d -> d < now } == true }
                .sortedByDescending { it.deadline }
            buildString {
                append("思源待交（学校待办，${shown.size} 项，时间为北京时间）：\n")
                if (shown.isEmpty()) append("（无）\n")
                shown.forEach { t ->
                    append("• [${t.courseName}] ${t.title}（${agentLmsTypeName(LmsActivityType.fromString(t.type))}；course_id ${t.courseId}，activity_id ${lmsTodoActivityId(t)}）")
                    lmsAgentTime(t.endTime)?.let { append("｜截止 $it") }
                    append('\n')
                }
                if (recent.isNotEmpty()) {
                    append("已交或已截止（本机记录）：\n")
                    recent.take(20).forEach { d ->
                        append("• [${d.courseName}] ${d.title}｜${if (d.submitted) "已交" else "已截止、未见提交"}")
                        lmsAgentTime(d.deadline)?.let { append("｜截止 $it") }
                        append('\n')
                    }
                }
            }.trimEnd()
        } catch (e: Exception) {
            propagate(e)
            ToolReply.failed("get_lms.assignments", errorDetail(e))
        }
    }

    private suspend fun lmsAssignmentsByScan(source: LmsSource): String {
        val terms = lmsTerms(lmsCourses(source))
        val current = currentLmsSemester(com.xjtu.toolbox.util.todayOnCampus())
        val term = terms.firstOrNull { it.label == current } ?: return ToolReply.empty("lms_assignments; term: $current")
        // 每门课一个请求：限 4 个同时发，不再一门一门排队
        val gate = kotlinx.coroutines.sync.Semaphore(4)
        val outlines = kotlinx.coroutines.coroutineScope {
            term.courses.map { c ->
                async {
                    c to gate.withPermit {
                        runCatching { ensureOwner(); source.courseOutline(c.id).activities }
                            .onFailure(::propagate)
                    }
                }
            }.map { it.await() }
        }
        val failed = outlines.filter { it.second.isFailure }.map { it.first.name }
        val due = outlines.flatMap { (c, result) ->
            result.getOrElse { emptyList() }
                .filter { it.type == LmsActivityType.HOMEWORK || it.type == LmsActivityType.EXAM }
                .map { c to it }
        }
        val failedNote = failed.takeIf { it.isNotEmpty() }?.let { "failed_courses: ${it.joinToString("、")}\n" }.orEmpty()
        if (due.isEmpty()) return failedNote + ToolReply.empty("lms_assignments; term: ${term.label}")
        val sorted = due.sortedBy { it.second.dueRaw() ?: "9999" }
        return buildString {
            append(failedNote)
            append("${term.label} 思源作业与测试（${sorted.size} 项，时间为北京时间）")
            if (sorted.size > 25) append("｜shown: 25/${sorted.size}")
            append("：\n")
            sorted.take(25).forEach { (c, a) ->
                append("• [${c.name}] ${a.title}（${agentLmsTypeName(a.type)}；course_id ${c.id}，activity_id ${a.id}）")
                a.agentTimeText().takeIf { it.isNotEmpty() }?.let { append("｜$it") }
                append("\n")
            }
        }.trimEnd()
    }

    private suspend fun getLmsActivityDetail(ref: LmsRef, present: (AgentWidget) -> Unit): String {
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
            ensureOwner()
            val a = if (brief.type == LmsActivityType.EXAM) brief else source.activityDetail(brief.id, brief)
            val files = a.uploads.map { LmsFileRef(it.id, it.name, it.readableSize) } +
                a.submissionList?.list?.firstOrNull()?.uploads.orEmpty().map { LmsFileRef(it.id, it.name, it.readableSize, mine = true) }
            if (files.isNotEmpty()) present(LmsFileWidget(c.name, a.title, c.id, brief.id, files.distinctBy { it.id }))
            buildString {
                courseHit.note?.let { append(it).append('\n') }
                append("${c.agentLabel()} ${agentLmsTypeName(a.type)}详情：${a.title}（id ${a.id}；时间为北京时间）\n")
                lmsAgentTime(a.startTime)?.let { append("开始：$it\n") }
                lmsAgentTime(a.visibleStartAt)?.let { append("可见：$it\n") }
                a.agentTimeText().takeIf { it.isNotEmpty() }?.let { append("$it\n") }
                if (a.isClosed) append("已关闭\n")
                if (a.type == LmsActivityType.HOMEWORK) {
                    when {
                        a.nonSubmitTimes -> append("提交次数：不限\n")
                        a.submitTimes != null -> append("提交次数上限：${a.submitTimes}，已交 ${a.userSubmitCount} 次\n")
                    }
                }
                // 跨模块无法 smart cast：先落成本地 val
                val desc = a.description
                if (!desc.isNullOrBlank()) append("说明：${plainText(desc).take(1200)}\n")
                if (a.uploads.isNotEmpty()) {
                    append("附件：\n")
                    a.uploads.forEach { u ->
                        append("• ${u.name}（${u.readableSize}；file=${u.id}）")
                        val url = u.downloadUrl.ifBlank { u.attachmentUrl.ifBlank { u.previewUrl } }
                        if (includeLinks && url.isNotBlank()) append(" $url")
                        append("\n")
                    }
                }
                a.submissionList?.list?.firstOrNull()?.let { s ->
                    append("提交状态：${s.statusLabel}，分数：${s.scoreDisplay}\n")
                    if (s.content.isNotBlank()) append("提交内容：${plainText(s.content).take(800)}\n")
                    if (s.uploads.isNotEmpty()) append("我的提交附件：${s.uploads.joinToString("、") { "${it.name}（file=${it.id}）" }}\n")
                    if (s.instructorComment.isNotBlank()) append("教师评语：${if (includeLinks) s.instructorComment else plainText(s.instructorComment)}\n")
                }
            }.trimEnd()
        } catch (e: Exception) {
            propagate(e)
            ToolReply.failed("get_lms_activity", errorDetail(e))
        }
    }

    /** 查找思源活动附件并交给宿主下载保存，复用与 [AgentTool] 相同的匹配规则。 */
    suspend fun saveAttachment(
        args: JsonObject,
        save: suspend (LmsDownloadJob) -> LmsDownloadResult,
    ): String = try {
        ensureOwner()
        val ref = args.lmsRef()
        val file = args.argStr("file")
        val c = when (val hit = findLmsCourse(source, ref)) {
            is LmsCourseHit.Ok -> hit.course
            is LmsCourseHit.Error -> return hit.reply
        }
        val brief = when (val hit = findLmsActivity(source, c, ref)) {
            is LmsActivityHit.Ok -> hit.activity
            is LmsActivityHit.Error -> return hit.reply
        }
        ensureOwner()
        val detail = if (brief.type == LmsActivityType.EXAM) brief else source.activityDetail(brief.id, brief)
        ensureOwner()
        val uploads = (detail.uploads + detail.submissionList?.list.orEmpty().flatMap { it.uploads })
            .distinctBy { Triple(it.id, it.name, it.downloadUrl) }
        val key = file?.trim().orEmpty()
        val exact = uploads.filter { it.id.toString() == key || it.name.equals(key, ignoreCase = true) }
        val matches = exact.ifEmpty { uploads.filter { key.isBlank() || it.name.contains(key, ignoreCase = true) } }
        if (matches.size > 1) {
            return "result: ambiguous_file; matches: ${matches.joinToString("; ") { "${it.name} (file=${it.id})" }}"
        }
        val upload = matches.singleOrNull()
            ?: return ToolReply.notFound("file", key, uploads.map { it.name })
        when (save(LmsDownloadJob(name = upload.name, mimeType = upload.type, folder = "", upload = upload))) {
            LmsDownloadResult.Ok -> "ok: saved; file: ${upload.name}; where: 我的 → 下载管理"
            LmsDownloadResult.SavedWithoutRecord -> "ok: saved; file: ${upload.name}; where: 所选位置（未写入下载记录）"
            LmsDownloadResult.Forbidden -> ToolReply.failed("save_file", "forbidden")
            LmsDownloadResult.Failed -> ToolReply.failed("save_file", "write")
        }
    } catch (e: Exception) {
        propagate(e)
        ToolReply.failed("save_file", errorDetail(e))
    }
}
