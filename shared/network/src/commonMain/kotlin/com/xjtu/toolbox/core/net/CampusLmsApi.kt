package com.xjtu.toolbox.core.net

import com.xjtu.toolbox.network.l10n.NetworkStrings
import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.lms.LmsActivityType
import com.xjtu.toolbox.lms.LmsBulletin
import com.xjtu.toolbox.lms.LmsNotification
import com.xjtu.toolbox.lms.LmsCategory
import com.xjtu.toolbox.lms.LmsCourseOutline
import com.xjtu.toolbox.lms.lmsCategoriesByType
import com.xjtu.toolbox.lms.LmsCourseSummary
import com.xjtu.toolbox.lms.LmsDownloadJob
import com.xjtu.toolbox.lms.LmsDownloadResult
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsReplayVideo
import com.xjtu.toolbox.lms.LmsSource
import com.xjtu.toolbox.lms.LmsUpload
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeBoolean
import com.xjtu.toolbox.util.safeDoubleOrNull
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeLong
import com.xjtu.toolbox.util.safeIntOrNull
import com.xjtu.toolbox.util.safeString
import com.xjtu.toolbox.util.safeStringOrNull
import io.ktor.client.HttpClient
import kotlin.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/** 思源学堂（`lms-new.xjtu.edu.cn`）的 serve 版取数：给 `:web` 用，实现 [LmsSource]。 */
class CampusLmsApi(
    private val client: HttpClient,
    private val baseUrl: String = "",
    /** 见 [ApiMode]：这一份取数只认 serve 契约。 */
    private val mode: ApiMode = ApiMode.CAMPUS_API,
) : LmsSource {

    private val coursesPath = "/api/lms/courses"
    private val activitiesPath = "/api/lms/activities"
    private val activityPath = "/api/lms/activity"
    private val outlinePath = "/api/lms/outline"
    private val notificationsPath = "/api/lms/notifications"
    private val bulletinsPath = "/api/lms/bulletins"
    private val unreadPath = "/api/lms/unread"
    private val duePath = "/api/lms/due"
    private val courseMatchPath = "/api/lms/course-match"

    /** 见类 KDoc：回放 / 直播的地址不投影，本端也没有下载队列 ⇒ 与桌面端同一条 seam。 */
    override val supportsVideoQueue: Boolean get() = false
    /** 见类 KDoc：附件的三个地址都不投影 ⇒ 预览与下载那一档整个不画。 */
    override val supportsDownload: Boolean get() = false

    /** 见类 KDoc：提交记录里有提交人姓名与学号 ⇒ 详情页整块不画。 */
    override val supportsSubmissionList: Boolean get() = false

    override suspend fun myCourses(): List<LmsCourseSummary> {
        requireServe()
        val data = client.serveData(NetworkStrings.current.lmsLoadCourses, baseUrl, coursesPath)
        val courses = data.arr("courses") ?: return emptyList()
        // ⚠️ `instructors` 不在响应里 ⇒ 解出来是空表。
        return AppJson.decodeFromJsonElement<List<LmsCourseSummary>>(courses)
    }

    override suspend fun courseActivities(courseId: Int): List<LmsActivity> {
        requireServe()
        val data = client.serveData(
            NetworkStrings.current.lmsLoadActivities,
            baseUrl,
            activitiesPath,
            listOf(COURSE_ID_PARAM to courseId.toString()),
        )
        return data.arr("activities").orEmpty().mapNotNull { element ->
            (element as? JsonObject)?.toBriefActivity()
        }
    }

    // ── 学堂消息与公告（serve 的 /notifications、/bulletins、/unread 与两个标已读）──

    override val supportsMessages: Boolean get() = mode == ApiMode.SERVE

    override suspend fun notifications(offset: Int): List<LmsNotification> {
        requireServe()
        val data = client.serveData(NetworkStrings.current.lmsLoadNotifications, baseUrl, notificationsPath, listOf("offset" to offset.toString()))
        return AppJson.decodeFromJsonElement(data.arr("notifications") ?: return emptyList())
    }

    override suspend fun bulletinDetail(id: Int, courseId: Int): LmsBulletin? {
        val data = client.serveData(NetworkStrings.current.lmsLoadBulletinDetail, baseUrl, "$bulletinsPath/detail",
            listOf("id" to id.toString(), COURSE_ID_PARAM to courseId.toString()))
        return AppJson.decodeFromJsonElement<List<LmsBulletin>>(data.arr("bulletins") ?: return null).singleOrNull()
    }

    override suspend fun orgBulletins(page: Int): List<LmsBulletin> = bulletins("org", page)

    override suspend fun allCourseBulletins(page: Int): List<LmsBulletin> = bulletins("course", page)

    private suspend fun bulletins(kind: String, page: Int): List<LmsBulletin> {
        requireServe()
        val data = client.serveData(NetworkStrings.current.lmsLoadBulletins, baseUrl, bulletinsPath, listOf("kind" to kind, "page" to page.toString()))
        return AppJson.decodeFromJsonElement(data.arr("bulletins") ?: return emptyList())
    }

    override suspend fun unreadNotificationCount(): Int =
        client.serveData(NetworkStrings.current.lmsLoadUnread, baseUrl, unreadPath)["notifications"].safeInt()

    override suspend fun unreadBulletinIds(org: Boolean): Set<Int> =
        client.serveData(NetworkStrings.current.lmsLoadUnread, baseUrl, unreadPath).arr(if (org) "orgBulletins" else "courseBulletins")
            .orEmpty().mapTo(HashSet()) { it.safeInt() }

    override suspend fun markBulletinRead(bulletin: LmsBulletin): Boolean =
        client.serveAction(baseUrl, "$bulletinsPath/read", "", listOf("id" to bulletin.id.toString(), COURSE_ID_PARAM to bulletin.courseId.toString())).readOk()

    override suspend fun markNotificationsRead(): Boolean =
        client.serveAction(baseUrl, "$notificationsPath/read", "").readOk()

    /** 信封成功只说明服务端处理了；学校认没认看 `data.ok`（学校拒了服务端照样回 code=0）。 */
    private fun ServeActionOutcome.readOk() = ok && data?.get("ok").safeBoolean()

    /** `GET /api/lms/outline`：活动加分栏；服务端还没有这个端点时退回活动列表加按类型归栏。 */
    override suspend fun courseOutline(courseId: Int): LmsCourseOutline {
        requireServe()
        val data = try {
            client.serveData(NetworkStrings.current.lmsLoadOutline, baseUrl, outlinePath, listOf(COURSE_ID_PARAM to courseId.toString()))
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            return super.courseOutline(courseId)
        }
        val activities = data.arr("activities").orEmpty().mapNotNull { (it as? JsonObject)?.toBriefActivity() }
        val categories = data.arr("categories").orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val key = o["key"].safeString().ifEmpty { return@mapNotNull null }
            LmsCategory(key, o.arr("activityIds").orEmpty().map { it.safeInt() })
        }
        val submitted = data.obj("homeworkSubmitted").orEmpty()
            .mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v.safeBoolean() } }.toMap()
        return LmsCourseOutline(activities, categories.ifEmpty { lmsCategoriesByType(activities) }, submitted)
    }

    override suspend fun activityDetail(activityId: Int, brief: LmsActivity?): LmsActivity {
        // 测试（type=exam）的详情在 /api/exams/{id}，不是活动详情：和 `:shared:data` 的 LmsApi 一样只用列表那条并指路网页
        if (brief?.type == LmsActivityType.EXAM) {
            return brief.copy(description = NetworkStrings.current.lmsQuizWebOnly)
        }
        requireServe()
        // `?courseId=` 必需且只能取自列表那条 brief：猜错会把别的活动的 `deadline` 画到这一页。
        val courseId = brief?.courseId?.takeIf { it > 0 }
            ?: throw UnsupportedOperationException(
                "serve activity detail endpoint requires courseId (GET $activityPath?$COURSE_ID_PARAM=&$ACTIVITY_ID_PARAM=), unavailable without brief",
            )
        val data = client.serveData(
            NetworkStrings.current.lmsLoadActivityDetail,
            baseUrl,
            activityPath,
            listOf(
                COURSE_ID_PARAM to courseId.toString(),
                ACTIVITY_ID_PARAM to activityId.toString(),
            ),
        )
        return data.toDetailActivity()
    }

    /** 见类 KDoc：契约没有「单问已提交次数」的端点（那个值就在详情里）。 */
    override suspend fun userSubmitCount(activityId: Int): Int = throw UnsupportedOperationException(
        "serve contract exposes submit count via homework.userSubmitCount in detail rather than a standalone endpoint",
    )

    override suspend fun htmlToPlainText(html: String): String = serveHtmlToPlainText(html)

    /** 见类 KDoc：附件的三个地址都不投影 ⇒ 那一枪没有可打的地方（屏上也不画入口）。 */
    override suspend fun uploadBytes(upload: LmsUpload): ByteArray? = throw UnsupportedOperationException(
        "serve contract does not proxy attachment bytes (LmsSource.supportsDownload = false)",
    )

    /** 见类 KDoc：落盘是宿主的活（`saveDownload` = 取字节 + 写下载位置），serve 这一层两样都没有。 */
    override suspend fun saveDownload(job: LmsDownloadJob): LmsDownloadResult = throw UnsupportedOperationException(
        "serve contract does not support local attachment download (LmsSource.supportsDownload = false)",
    )

    /** 见类 KDoc：那是宿主的下载队列（Android 的下载管理）。 */
    override suspend fun queueReplayVideos(
        courseName: String,
        activityTitle: String,
        activityId: Int,
        videos: List<LmsReplayVideo>,
    ): Int = throw UnsupportedOperationException(
        "serve contract does not support replay download queue (supportsVideoQueue = false)",
    )

    /** 见类 KDoc：没有落盘位置，就没有「下载到哪儿」这句话可显示。 */
    override fun publicPathLabel(): String = throw UnsupportedOperationException(
        "serve contract has no local file path (LmsSource.supportsDownload = false," +
            "docs/api-contract.md）",
    )
    // ── 作业截止与思源课程配对 ────────────────────

    /**
     * `GET /api/lms/due`：日程页「接下来」那一档要的作业截止。
     *
     * 服务端读的是它自己落盘的那一份（`LmsDueStore`）—— **本端不为此请求学堂**。
     * 读不到就是空表（服务端侧也是这套语义），不是错误。
     */
    suspend fun dueHomeworks(): List<LmsDue> {
        requireServe()
        val data = client.serveData(NetworkStrings.current.lmsLoadDue, baseUrl, duePath)
        return data.arr("items").orEmpty().mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            LmsDue(
                courseId = row["courseId"].safeInt(),
                courseName = row["courseName"].safeString(),
                activityId = row["activityId"].safeInt(),
                title = row["title"].safeString(),
                // 上游给的截止文本原样留（屏上自己按它排「接下来」的序，本层不编一个时刻）
                deadline = row["deadline"].safeString(),
                submitted = row["submitted"].safeBoolean(),
                // 这一格是 ISO-8601；转不动就是 0（= 不知道什么时候拉的）
                fetchedAt = row["fetchedAt"].safeString().trim().let { iso ->
                    if (iso.isEmpty()) 0L
                    else runCatching { Instant.parse(iso).toEpochMilliseconds() }.getOrDefault(0L)
                },
                exam = row["exam"].safeBoolean(),
            )
        }
    }

    /**
     * `GET /api/lms/course-match`：这门课在思源学堂对应哪门（判据是 `:model` 那份纯函数，服务端跑）。
     *
     * `matched:false` ⇒ `null`（「没有对应」不是错误）；课程号与课程名不能都给空（服务端会回 `400`）。
     */
    suspend fun courseMatch(
        courseCode: String,
        courseName: String,
        teacher: String = "",
    ): LmsCourseSummary? {
        requireServe()
        val data = client.serveData(
            NetworkStrings.current.lmsMatchCourses,
            baseUrl,
            courseMatchPath,
            listOf(
                "courseCode" to courseCode,
                "courseName" to courseName,
                "teacher" to teacher,
            ),
        )
        val course = data["course"] as? JsonObject ?: return null
        return runCatching { AppJson.decodeFromJsonElement<LmsCourseSummary>(course) }.getOrNull()
    }



    private fun requireServe() {
        if (mode != ApiMode.SERVE) {
            serveOnly("lms", "$coursesPath + $activitiesPath + $activityPath + $duePath + $courseMatchPath")
        }
    }

}

// ── 投影（serve DTO → `:core` 模型）────────────────────────────────────

/** 列表里的一条活动。 */
private fun JsonObject.toBriefActivity() = LmsActivity(
    id = this["id"].safeInt(),
    courseId = this["courseId"].safeInt(),
    type = LmsActivityType.fromString(this["type"].safeString()),
    typeValue = this["type"].safeString(),
    title = this["title"].safeString(),
    // `moduleId` 那一类可空格用 `safeIntOrNull`：JSON null 与缺字段都是「不知道」，不是 0
    moduleId = this["moduleId"].safeIntOrNull(),
    startTime = this["startTime"].safeStringOrNull(),
    visibleStartAt = this["visibleStartAt"].safeStringOrNull(),
    endTime = this["endTime"].safeStringOrNull(),
    deadline = this["deadline"].safeStringOrNull(),
    submitByGroup = this["submitByGroup"].safeBoolean(),
    published = this["published"].safeBoolean(),
    createdAt = this["createdAt"].safeString(),
    updatedAt = this["updatedAt"].safeString(),
    isClosed = this["isClosed"].safeBoolean(),
)

/** 详情：通用格 + 三个按类型只出现一格的块（`homework` / `lesson` / `live`，另两块是 `null`）摊回 `:core` 那个扁平模型（`LmsActivity` 就是扁的）。 */
private fun JsonObject.toDetailActivity(): LmsActivity {
    val homework = obj("homework")
    val lesson = obj("lesson")
    val live = obj("live")
    val uploads = arr("uploads").orEmpty().mapNotNull { element ->
        val row = element as? JsonObject ?: return@mapNotNull null
        // 附件只端元数据：三个地址与 referenceId/status 那些都不投影 ⇒ 留模型的默认值
        LmsUpload(
            id = row["id"].safeInt(),
            name = row["name"].safeString(),
            type = row["type"].safeString(),
            size = row["size"].safeLong(),
        )
    }
    return LmsActivity(
        id = this["id"].safeInt(),
        courseId = this["courseId"].safeInt(),
        type = LmsActivityType.fromString(this["type"].safeString()),
        typeValue = this["type"].safeString(),
        title = this["title"].safeString(),
        moduleId = this["moduleId"].safeIntOrNull(),
        startTime = this["startTime"].safeStringOrNull(),
        visibleStartAt = this["visibleStartAt"].safeStringOrNull(),
        endTime = this["endTime"].safeStringOrNull(),
        // 服务端并进来的那一个（见类 KDoc）：本端不自己并，也不拿 `endTime` 顶上
        deadline = this["deadline"].safeStringOrNull(),
        published = this["published"].safeBoolean(),
        createdAt = this["createdAt"].safeString(),
        updatedAt = this["updatedAt"].safeString(),
        isClosed = this["isClosed"].safeBoolean(),
        description = this["description"].safeStringOrNull(),
        uploads = uploads,
        // ── homework 块（不是作业时整块是 null ⇒ 这些格保持默认值）──
        submitByGroup = this["submitByGroup"].safeBoolean(),
        groupId = homework?.get("groupId").safeIntOrNull(),
        groupSetName = homework?.get("groupSetName").safeStringOrNull(),
        userSubmitCount = homework?.get("userSubmitCount").safeInt() ?: 0,
        averageScore = homework?.get("averageScore").safeDoubleOrNull(),
        highestScore = homework?.get("highestScore").safeDoubleOrNull(),
        lowestScore = homework?.get("lowestScore").safeDoubleOrNull(),
        hasScoreCount = homework?.get("hasScoreCount").safeIntOrNull(),
        submitTimes = homework?.get("submitTimes").safeIntOrNull(),
        nonSubmitTimes = homework?.get("nonSubmitTimes").safeBoolean() ?: false,
        // ── lesson 块：只给条数，视频列表与地址不投影 ──
        lessonStart = lesson?.get("lessonStart").safeStringOrNull(),
        lessonEnd = lesson?.get("lessonEnd").safeStringOrNull(),
        replayVideoCount = lesson?.get("replayVideoCount").safeInt() ?: 0,
        // ── live 块：房间那几格是，流地址与回放列表不是 ──
        liveRoomName = live?.get("liveRoomName").safeStringOrNull(),
        liveRoomCode = live?.get("liveRoomCode").safeStringOrNull(),
        liveStatus = live?.get("liveStatus").safeStringOrNull(),
        externalLiveId = live?.get("externalLiveId").safeIntOrNull(),
        viewLive = live?.get("viewLive").safeBoolean() ?: false,
        viewRecord = live?.get("viewRecord").safeBoolean() ?: false,
    )
}

/** 详情正文（HTML）转纯文本 —— serve 形态下的降级读法。 */
private fun serveHtmlToPlainText(html: String): String {
    // 先把「换行」标出来（用一个正文里不会出现的哨兵字符），免得后面的空白归一化把它吃掉
    val marked = html
        .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), NEWLINE_MARK)
        .replace(Regex("</(p|div|li|h[1-6]|tr|blockquote)\\s*>", RegexOption.IGNORE_CASE), NEWLINE_MARK)
    val stripped = marked.replace(Regex("<[^>]*>"), "")
        .replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&amp;", "&")
    return stripped.split(NEWLINE_MARK)
        .joinToString("\n") { it.replace(Regex("[ \\t\\r\\n\\u00A0]+"), " ").trim() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}

/** 见 [serveHtmlToPlainText]：标换行用的哨兵（HTML 正文里不会出现的控制字符）。 */
private const val NEWLINE_MARK = "\u0000"

private const val COURSE_ID_PARAM = "courseId"
private const val ACTIVITY_ID_PARAM = "activityId"
