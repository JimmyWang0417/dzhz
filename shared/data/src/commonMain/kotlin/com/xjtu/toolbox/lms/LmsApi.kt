package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeLong
import com.xjtu.toolbox.util.safeStringOrNull
import com.xjtu.toolbox.util.safeBoolean
import com.xjtu.toolbox.util.longValue
import com.xjtu.toolbox.util.doubleValue
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.isObject
import com.xjtu.toolbox.util.isArray
import com.xjtu.toolbox.util.arr
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import com.xjtu.toolbox.platform.Log
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.decodeUrlComponentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private const val TAG = "LmsApi"

/** 新站分页接口一页取多少条、最多取几页（防接口异常时死循环）。 */
private const val PAGE_SIZE = 100
private const val MAX_PAGES = 50

/** 公告列表的查询条件，照新站公告页。 */
private const val BULLETIN_CONDITIONS = """{"start_date":null,"end_date":null,"keyword":""}"""

/** 学生能收到的学堂消息类型（消息接口要客户端点名），分组见 [LmsNotificationGroups]。 */
private val NOTIFICATION_TYPES = LmsNotificationGroups.ALL.flatMap { it.types }

// ════════════════════════════════════════
//  JSON 安全扩展
// ════════════════════════════════════════

private fun JsonElement?.safeArray(): JsonArray =
    if (this == null || this.isNull || !this.isArray) JsonArray(emptyList()) else this.jsonArray

private fun JsonElement?.safeObject(): JsonObject? =
    if (this == null || this.isNull || !this.isObject) null else this.jsonObject

/**
 * 把列表级的字段并进详情：只补详情缺的，不覆盖详情已有的。
 *
 * `deadline` 上游只在列表里给（详情 79 个键里没有），只能这样拿。合并不到时才退回
 * [LmsActivity.endTime]——它和真截止最多差 20 天，但总比显示"未设置截止时间"强。
 */
fun LmsActivity.mergeBrief(brief: LmsActivity?): LmsActivity {
    val start = startTime?.takeIf { it.isNotBlank() } ?: brief?.startTime?.takeIf { it.isNotBlank() }
    val visibleStart = visibleStartAt?.takeIf { it.isNotBlank() } ?: brief?.visibleStartAt?.takeIf { it.isNotBlank() }
    val end = endTime?.takeIf { it.isNotBlank() } ?: brief?.endTime?.takeIf { it.isNotBlank() }
    // 截止时间只对作业有意义；课堂、页面的 end_time 是"结束"，别把它存成"截止"
    val due = if (type != LmsActivityType.HOMEWORK) {
        deadline?.takeIf { it.isNotBlank() } ?: brief?.deadline?.takeIf { it.isNotBlank() }
    } else {
        deadline?.takeIf { it.isNotBlank() }
            ?: brief?.deadline?.takeIf { it.isNotBlank() }
            ?: end
    }
    val catId = topicCategoryId ?: brief?.topicCategoryId
    val count = if (topicCount > 0) topicCount else (brief?.topicCount ?: 0)
    return copy(
        startTime = start,
        visibleStartAt = visibleStart,
        endTime = end,
        deadline = due,
        topicCategoryId = catId,
        topicCount = count
    )
}

/**
 * 活动正文：作业/课件在 `data.description`，页面型（课程简介、教学进度、课程考核构成、
 * 平时成绩细则）在 `data.content`。两处都试一次——实测页面型的 description 长度是 0，
 * 正文只在 content 里；讨论区的说明则在 description 里。
 */
fun lmsActivityBody(data: JsonObject?): String? =
    data?.get("description").safeStringOrNull()?.takeIf { it.isNotBlank() }
        ?: data?.get("content").safeStringOrNull()?.takeIf { it.isNotBlank() }

internal fun extractUpload(obj: JsonObject, baseUrl: String = LmsLogin.BASE_URL): LmsUpload {
    val uploadId = obj.get("id").safeInt()
    val refId = obj.get("reference_id").safeInt()
    return LmsUpload(
        id = uploadId,
        name = obj.get("name").safeStringOrNull() ?: "",
        type = obj.get("type").safeStringOrNull() ?: "",
        size = obj.get("size").safeLong(),
        referenceId = refId,
        status = obj.get("status").safeStringOrNull() ?: "",
        createdAt = obj.get("created_at").safeStringOrNull() ?: "",
        updatedAt = obj.get("updated_at").safeStringOrNull() ?: "",
        downloadUrl = if (uploadId > 0) "$baseUrl/api/uploads/$uploadId/blob" else "",
        previewUrl = if (refId > 0) "$baseUrl/api/uploads/reference/document/$refId/url?preview=true" else ""
    )
}

internal fun extractBulletin(obj: JsonObject, courseId: Int, baseUrl: String = LmsLogin.BASE_URL): LmsBulletin {
    val createdByObj = obj.get("created_by").safeObject()
    val updatedByObj = obj.get("updated_by").safeObject()
    val uploads = obj.get("uploads").safeArray().mapNotNull { elem ->
        try { extractUpload(elem.jsonObject, baseUrl).copy(courseId = courseId) } catch (_: Exception) { null }
    }
    return LmsBulletin(
        id = obj.get("id").safeInt(),
        courseId = courseId,
        title = obj.get("title").safeStringOrNull() ?: "",
        content = obj.get("content").safeStringOrNull() ?: "",
        createdAt = obj.get("created_at").safeStringOrNull() ?: "",
        updatedAt = obj.get("updated_at").safeStringOrNull(),
        createdBy = LmsBulletinAuthor(
            id = createdByObj?.get("id").safeInt(),
            name = createdByObj?.get("name").safeStringOrNull() ?: ""
        ),
        updatedBy = updatedByObj?.let {
            LmsBulletinAuthor(
                id = it.get("id").safeInt(),
                name = it.get("name").safeStringOrNull() ?: ""
            )
        },
        startTime = obj.get("start_time").safeStringOrNull(),
        endTime = obj.get("end_time").safeStringOrNull(),
        targets = obj.get("targets").safeArray().mapNotNull { it.safeStringOrNull() },
        targetsName = obj.get("targets_name").safeArray().mapNotNull { it.safeStringOrNull() },
        classificationId = obj.get("classification_id").safeInt().takeIf { courseId == 0 && it > 0 },
        uploads = uploads
    )
}

// ════════════════════════════════════════
//  LmsApi — 思源学堂 API 封装
// ════════════════════════════════════════

class LmsApi(private val site: SiteSession) {

    private val baseUrl = LmsLogin.BASE_URL
    private val rmsBaseUrl = "https://rms-v5.xjtu.edu.cn"

    // 缓存
    private var cachedUserInfo: LmsUserInfo? = null
    // 回放列表和两种播放凭证：都会过期（地址带签名、凭证有时效），只缓存一会儿；空列表不缓存——
    // 刚下课回放还没生成时进过一次，过一阵再进要能看到
    private val replayVideoCache = ExpiringCache<String, List<LmsReplayVideo>>(REPLAY_CACHE_MS)
    private val playerTokenCache = ExpiringCache<Int, String>(REPLAY_CACHE_MS)
    private val rmsTokenCache = ExpiringCache<Int, String>(REPLAY_CACHE_MS)

    // ── 公有接口 ──────────────────────────

    /**
     * 获取当前登录用户基本信息
     * 返回值来自 /user/index 页面中的 globalData.user
     */
    suspend fun getUserInfo(refresh: Boolean = false): LmsUserInfo {
        if (!refresh) cachedUserInfo?.let { return it }

        val page = getIndexPage()
        val userBlock = extractJsBlock(page, "user", "dept")
        val deptBlock = extractJsBlock(page, "dept", "locale")

        val info = LmsUserInfo(
            id = extractJsKeyValue(userBlock, "id")?.toIntOrNull() ?: 0,
            name = extractJsKeyValue(userBlock, "name") ?: "",
            userNo = extractJsKeyValue(userBlock, "userNo") ?: "",
            orgId = extractJsKeyValue(userBlock, "orgId")?.toIntOrNull() ?: 0,
            mobile = extractJsKeyValue(userBlock, "mobile") ?: "",
            orgName = extractJsKeyValue(userBlock, "orgName") ?: "",
            orgCode = extractJsKeyValue(userBlock, "orgCode") ?: "",
            role = extractJsKeyValue(userBlock, "role") ?: "",
            hasAiAbility = extractJsKeyValue(userBlock, "hasAiAbility") == "true",
            dept = LmsDepartment(
                id = extractJsKeyValue(deptBlock, "id")?.toIntOrNull() ?: 0,
                name = extractJsKeyValue(deptBlock, "name") ?: "",
                code = extractJsKeyValue(deptBlock, "code") ?: ""
            )
        )
        // 2.0 的 /user/index 不一定还是旧版服务端页面，取不到 id 就退到 /api/profile（#826 记的 uid 来源）
        val resolved = if (info.id <= 0) {
            getJson("$baseUrl/api/profile")?.let { p ->
                info.copy(id = p.get("id").safeInt(), name = p.get("name").safeStringOrNull() ?: info.name)
            } ?: info
        } else info
        // 页面和 profile 都可能暂时缺少 uid。下次课堂或学习统计刷新要能重新取。
        cachedUserInfo = resolved.takeIf { it.id > 0 }
        return resolved
    }

    /**
     * 获取我的课程列表
     */
    suspend fun getMyCourses(): List<LmsCourseSummary> {
        // 错误页、非 JSON、缺 courses 键都抛：不能显示成「没有课程」（#1008）
        val data = requireJson(authenticatedRequest("$baseUrl/api/my-courses").post(EMPTY_JSON_BODY).build())
        val courses = data.arr("courses") ?: throw LmsBadResponse("课程列表响应缺少 courses，顶层键=${data.keys}")
        return courses.mapNotNull { elem ->
            try {
                val obj = elem.jsonObject
                extractCourseSummary(obj)
            } catch (e: Exception) {
                Log.w(TAG, "getMyCourses: skip bad course", e)
                null
            }
        }
    }

    /**
     * 学堂首页待办：网页上的「测试」不在课程活动列表的作业里，只能从这里拿。
     * 响应不是 `{todo_list:[…]}` 时抛错，调用方别把它当成「没有待办」。
     */
    suspend fun getTodos(): List<LmsTodo> {
        val data = getJson("$baseUrl/api/todos?no-intercept=true") ?: throw RuntimeException("获取待办失败")
        val list = data.arr("todo_list") ?: throw RuntimeException("待办响应缺少 todo_list，顶层键=${data.keys}")
        return list.mapNotNull { elem ->
            val o = elem.safeObject() ?: return@mapNotNull null
            LmsTodo(
                type = o.get("type").safeStringOrNull().orEmpty(),
                id = o.get("id").safeInt(),
                courseId = o.get("course_id").safeInt(),
                courseName = o.get("course_name").safeStringOrNull().orEmpty(),
                title = o.get("title").safeStringOrNull().orEmpty(),
                endTime = o.get("end_time").safeStringOrNull()?.takeIf { it.isNotBlank() },
            )
        }
    }

    /**
     * 获取课程活动列表
     */
    suspend fun getCourseActivities(courseId: Int): List<LmsActivity> =
        fetchCourseActivities(courseId) ?: throw LmsBadResponse("课程活动响应不对")

    /** 同 [getCourseActivities]，但响应不对（空、不是对象、没有 activities 键）时返回 null，和「这门课确实没活动」分开。 */
    private suspend fun fetchCourseActivities(courseId: Int): List<LmsActivity>? {
        val data = getJson("$baseUrl/api/courses/$courseId/activities")
        if (data == null) {
            Log.w(TAG, "getCourseActivities($courseId): 响应为空或非 JSON 对象")
            return null
        }
        val activities = data.arr("activities")
        if (activities == null) {
            // 首页统计发现某些课程恒返回 0 条活动，这里把顶层键打出来，
            // 便于确认是响应结构变了（不再是 {activities:[...]}）还是课程本身没内容。
            Log.w(TAG, "getCourseActivities($courseId): 无 activities 键，顶层键=${data.keys}")
            return null
        }
        Log.d(TAG, "getCourseActivities($courseId): ${activities.size} 条")
        return activities.mapNotNull { elem ->
            try {
                val obj = elem.jsonObject
                extractActivityBrief(obj)
            } catch (e: Exception) {
                Log.w(TAG, "getCourseActivities: skip bad activity", e)
                null
            }
        }
    }

    /**
     * 一门课的全部活动加分栏，照新站课程页（前端 `getCategoryAvailability` 与各分栏页）：
     * 活动 = `/activities` + `/exams`（测试不在活动列表里）；分栏以学校各分栏接口为准——
     * 课件 `/coursewares`、作业 `/homework-activities`、测试 `/exams`、直播 `/live-activities`；
     * 讨论区、问卷与类型一一对应；都没认领的进「其他」。某个分栏接口失败，那一栏按类型归，不让整页空掉。
     */
    suspend fun getCourseOutline(courseId: Int): LmsCourseOutline {
        val fetched = fetchCourseActivities(courseId)
        val base = fetched.orEmpty()
        /** 某一栏拉不到就退回按类型归栏；取消照常往上抛。 */
        suspend fun tab(name: String, fetch: suspend () -> List<JsonObject>): List<JsonObject>? = try {
            fetch()
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "getCourseOutline($courseId): $name 失败 ${e.message}")
            null
        }
        val exams = tab("exams") { pagedItems("$baseUrl/api/courses/$courseId/exams", "exams") }
        val coursewares = tab("coursewares") {
            pagedItems("$baseUrl/api/course/$courseId/coursewares", "activities",
                "conditions" to """{"category":"all","itemsSortBy":{"predicate":"chapter","reverse":false}}""")
        }
        val homeworks = tab("homework-activities") { pagedItems("$baseUrl/api/courses/$courseId/homework-activities", "homework_activities") }

        val baseIds = base.mapTo(HashSet()) { it.id }
        val examActivities = exams.orEmpty().map { o ->
            extractActivityBrief(o).let { a ->
                a.copy(id = lmsExamActivityId(a.id), type = LmsActivityType.EXAM, typeValue = a.typeValue.ifEmpty { LmsActivityType.EXAM.value })
            }
        }
        // 分栏接口里有、活动列表里没有的也收进来
        val extra = (coursewares.orEmpty() + homeworks.orEmpty()).map(::extractActivityBrief)
            .filter { it.id !in baseIds }.distinctBy { it.id }
        val all = base + examActivities + extra
        val byType = lmsCategoriesByType(all).associate { it.key to it.activityIds }

        val claimed = HashMap<String, List<Int>>()
        claimed[LmsCategoryKeys.COURSEWARE] = coursewares?.map { it.get("id").safeInt() } ?: byType[LmsCategoryKeys.COURSEWARE].orEmpty()
        claimed[LmsCategoryKeys.HOMEWORK] = homeworks?.map { it.get("id").safeInt() } ?: byType[LmsCategoryKeys.HOMEWORK].orEmpty()
        claimed[LmsCategoryKeys.EXAM] = if (exams != null) examActivities.map { it.id } else byType[LmsCategoryKeys.EXAM].orEmpty()
        claimed[LmsCategoryKeys.FORUM] = byType[LmsCategoryKeys.FORUM].orEmpty()
        claimed[LmsCategoryKeys.QUESTIONNAIRE] = byType[LmsCategoryKeys.QUESTIONNAIRE].orEmpty()

        // 直播栏要客户端给类型：把还没认领的那些类型交给学校，它认的就是直播
        val taken = claimed.values.flatten().toHashSet()
        val rest = all.filter { it.id !in taken }
        val restTypes = rest.map { it.typeValue }.filter { it.isNotEmpty() }.distinct()
        claimed[LmsCategoryKeys.LIVE] = if (restTypes.isEmpty()) emptyList() else tab("live-activities") {
            pagedItems("$baseUrl/api/courses/$courseId/live-activities", "items", *restTypes.map { "types[]" to it }.toTypedArray())
        }?.map { it.get("id").safeInt() } ?: byType[LmsCategoryKeys.LIVE].orEmpty()
        val liveTaken = claimed.getValue(LmsCategoryKeys.LIVE).toHashSet()
        claimed[LmsCategoryKeys.OTHER] = rest.map { it.id }.filter { it !in liveTaken }

        val ids = all.mapTo(HashSet()) { it.id }
        val categories = LmsCategoryKeys.ORDER.mapNotNull { key ->
            claimed[key]?.filter { it in ids }?.distinct()?.takeIf { it.isNotEmpty() }?.let { LmsCategory(key, it) }
        }
        val submitted = homeworks.orEmpty().associate { o ->
            o.get("id").safeInt() to (o.get("submitted").safeBoolean() || o.get("user_submit_count").safeInt() > 0)
        }
        Log.d(TAG, "getCourseOutline($courseId): ${all.size} 条，分栏 ${categories.map { "${it.key}=${it.activityIds.size}" }}")
        // 活动列表和作业栏都没拿到：作业可能一条都没收进来，标出来，别让上面当成「都交了」
        return LmsCourseOutline(all, categories, submitted, homeworkComplete = fetched != null || homeworks != null)
    }

    // ── 公告与学堂消息（新站；接口与已读规则见 #826）──────────────

    /** 课程公告复用单课列表，避免逐页遍历所有课程的公告。 */
    suspend fun getBulletinDetail(id: Int, courseId: Int): LmsBulletin? {
        if (id <= 0 || courseId < 0) return null
        if (courseId > 0) return getCourseBulletins(courseId).firstOrNull { it.id == id }
        val data = getJson("$baseUrl/api/org-bulletin/bulletins/$id") ?: return null
        val detail = extractOrgBulletinDetail(data, id, baseUrl) ?: return null
        return listOf(detail).withOrgClassifications(::orgClassifications).single()
    }

    private val classificationCache = ExpiringCache<String, Map<Int, String>>(15 * 60_000L)

    private suspend fun orgClassifications(): Map<Int, String> {
        val path = "/api/org-bulletin/classifications"
        classificationCache[path]?.let { return it }
        return parseOrgClassifications(learningJson(path)).also { classificationCache[path] = it }
    }

    /** 全校公告第 [page] 页（新到旧）；不属于哪门课，courseId 记 0。 */
    suspend fun getOrgBulletins(page: Int = 1): List<LmsBulletin> =
        pageOf("$baseUrl/api/org-bulletin/bulletins", "bulletins", page, "conditions" to BULLETIN_CONDITIONS)
            .map { extractBulletin(it, 0, baseUrl) }
            .withOrgClassifications(::orgClassifications)

    /** 所有课程公告的汇总第 [page] 页，每条带自己的课程 id。 */
    suspend fun getAllCourseBulletins(page: Int = 1): List<LmsBulletin> =
        pageOf("$baseUrl/api/course-bulletins", "bulletins", page, "conditions" to BULLETIN_CONDITIONS)
            .map {
                val courseId = it.get("course_id").safeInt()
                if (courseId <= 0) throw LmsBadResponse("课程公告缺少有效的课程编号")
                extractBulletin(it, courseId, baseUrl)
            }

    /** 未读公告的 id：[org] = 全校公告，否则课程公告。 */
    suspend fun unreadBulletinIds(org: Boolean): Set<Int> {
        val url = (if (org) "$baseUrl/api/org-bulletin/bulletins" else "$baseUrl/api/course-bulletins").toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id")
            .addQueryParameter("conditions", """{"unread":true}""")
            .build().toString()
        return getJson(url)?.arr("bulletins").orEmpty().mapNotNullTo(HashSet()) { it.safeObject()?.get("id")?.safeInt() }
    }

    /**
     * 用户打开公告时标记已读（新站同一时机）：课程公告 `POST /api/bulletins/{id}/read?org_id=`，
     * 全校公告 `POST /api/org-bulletin/bulletins/{id}/read`，成功都回 201。后台拉取一律不标。
     */
    suspend fun markBulletinRead(bulletin: LmsBulletin): Boolean {
        val url = if (bulletin.courseId == 0) "$baseUrl/api/org-bulletin/bulletins/${bulletin.id}/read"
        else "$baseUrl/api/bulletins/${bulletin.id}/read".toHttpUrl().newBuilder()
            .addQueryParameter("org_id", getUserInfo().orgId.toString()).build().toString()
        return postStatus(url) in 200..299
    }

    /** 学堂消息第 [offset] 条起的 [limit] 条（新到旧），类型照新站学生能看到的那几组。 */
    suspend fun getNotifications(offset: Int = 0, limit: Int = LMS_MESSAGE_PAGE_SIZE): List<LmsNotification> {
        val builder = "$baseUrl/ntf/users/${getUserInfo().id}/notifications".toHttpUrl().newBuilder()
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("offset", offset.toString())
            .addQueryParameter("additionalFields", "total_count")
            .addQueryParameter("removed", "only_mobile")
        NOTIFICATION_TYPES.forEach { builder.addQueryParameter("types", it) }
        val data = getJson(builder.build().toString()) ?: throw RuntimeException("获取学堂消息失败")
        return data.arr("notifications").orEmpty().mapNotNull { it.safeObject()?.let(::extractNotification) }
    }

    /** 学堂消息的未读数。 */
    suspend fun unreadNotificationCount(): Int {
        val builder = "$baseUrl/ntf/users/${getUserInfo().id}/notifications/unread-count".toHttpUrl().newBuilder()
        NOTIFICATION_TYPES.forEach { builder.addQueryParameter("types", it) }
        return getJson(builder.build().toString())?.get("unread_count").safeInt()
    }

    /** 把这些类型的消息全部标成已读（新站按类型批量标，没有按条的接口）。 */
    suspend fun markNotificationsRead(types: Collection<String> = NOTIFICATION_TYPES): Boolean {
        val builder = "$baseUrl/ntf/users/${getUserInfo().id}/notifications/read".toHttpUrl().newBuilder()
        types.forEach { builder.addQueryParameter("types", it) }
        return postStatus(builder.build().toString()) in 200..299
    }

    /** 新站分页接口的一页。 */
    private suspend fun pageOf(url: String, key: String, page: Int, vararg query: Pair<String, String>): List<JsonObject> {
        val builder = url.toHttpUrl().newBuilder()
            .addQueryParameter("page", page.toString())
            .addQueryParameter("page_size", LMS_MESSAGE_PAGE_SIZE.toString())
        query.forEach { (k, v) -> builder.addQueryParameter(k, v) }
        val data = getJson(builder.build().toString()) ?: throw RuntimeException("$url 无响应")
        return data.arr(key).orEmpty().mapNotNull { it.safeObject() }
    }

    /** 无请求体的 POST，只要状态码。 */
    private suspend fun postStatus(url: String): Int {
        val req = authenticatedRequest(url).post("".toRequestBody(null)).build()
        return site.executeWithReAuth(req).use { it.code }
    }

    /** 新站分页列表接口逐页取完（`page` / `page_size` / `pages`），[key] 是条目所在的键。 */
    private suspend fun pagedItems(url: String, key: String, vararg query: Pair<String, String>): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        var page = 1
        while (page <= MAX_PAGES) {
            val builder = url.toHttpUrl().newBuilder()
                .addQueryParameter("page", page.toString())
                .addQueryParameter("page_size", PAGE_SIZE.toString())
            query.forEach { (k, v) -> builder.addQueryParameter(k, v) }
            val data = getJson(builder.build().toString()) ?: throw RuntimeException("$url 无响应")
            val items = data.arr(key) ?: throw RuntimeException("$url 缺少 $key，顶层键=${data.keys}")
            items.forEach { it.safeObject()?.let(out::add) }
            val pages = data.get("pages").safeInt(1)
            if (items.isEmpty() || page >= pages) break
            page++
        }
        return out
    }

    /**
     * 获取课程公告列表
     */
    suspend fun getCourseBulletins(courseId: Int): List<LmsBulletin> {
        val data = requireJson(authenticatedRequest("$baseUrl/api/courses/$courseId/bulletins").get().build())
        val bulletins = data.arr("bulletins") ?: throw LmsBadResponse("课程公告响应缺少 bulletins，顶层键=${data.keys}")
        return bulletins.mapNotNull { elem ->
            try {
                val obj = elem.jsonObject
                extractBulletin(obj, courseId, baseUrl)
            } catch (e: Exception) {
                Log.w(TAG, "getCourseBulletins: skip bad bulletin", e)
                null
            }
        }
    }

    /**
     * 获取活动详细信息
     * - homework 类型自动注入 submissionList
     * - lesson 类型自动注入 replayVideos + replayDownloadUrls
     *
     * [brief] 传列表里那条（[getCourseActivities] 的返回值）：**详情接口不返回 `deadline`**
     * （实测 79 个键里没有，只有列表有），不传就只能退回 `endTime`。
     */
    suspend fun getActivityDetail(activityId: Int, brief: LmsActivity? = null): LmsActivity {
        // 测试的详情在 /api/exams/{id}，不是活动详情；没有样本就不猜字段，只用列表里的信息并指路网页
        if (brief?.type == LmsActivityType.EXAM) {
            return brief.copy(description = "测试需要在思源学堂网页端作答，这里只显示时间安排。")
        }
        val data = getJson("$baseUrl/api/activities/$activityId")
            ?: throw RuntimeException("获取活动详情失败")
        var detail = extractActivityDetail(data)

        // homework → 自动注入提交列表及批改附件
        if (detail.type == LmsActivityType.HOMEWORK) {
            try {
                val submissionList = getSubmissionList(activityId, activityDetail = data)
                val enrichedItems = submissionList.list.map { sub -> injectMarkedAttachments(sub) }
                detail = detail.copy(submissionList = submissionList.copy(list = enrichedItems))
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                // submissionList 留 null：界面据此显示「没拉到」，和空列表（真没交）分开
                Log.w(TAG, "getActivityDetail: failed to get submissions for $activityId", e)
            }
        }

        return detail.mergeBrief(brief)
    }

    /** 作业已提交次数。列表接口不给 `user_submit_count`，只有详情有。 */
    suspend fun getUserSubmitCount(activityId: Int): Int =
        (getJson("$baseUrl/api/activities/$activityId") ?: throw RuntimeException("获取活动详情失败"))
            .get("user_submit_count").safeInt()

    /**
     * 获取讨论区分区下的帖子列表
     * URL 参照 HAR 抓包：/api/forum/categories/{categoryId}
     */
    suspend fun getForumCategoryTopics(categoryId: Int, page: Int = 1): LmsForumCategoryResult {
        val conditions = """{"topic_sort_by":{"predicate":"lastUpdatedDate","reverse":true}}"""
        val encodedConditions = java.net.URLEncoder.encode(conditions, "UTF-8")
        val fields = "id,title,created_by(id,name,nickname,comment),group_id,created_at,updated_at,content,read_replies(reply_id),reply_count,unread_reply_count,like_count,current_user_read,current_user_liked,in_common_category,enrollments(roles,aliases),has_matched_replies,uploads"
        val url = "$baseUrl/api/forum/categories/$categoryId?conditions=$encodedConditions&fields=$fields&page=$page"
        val data = requireJson(authenticatedRequest(url).get().build())
        val result = data.get("result").safeObject() ?: throw LmsBadResponse("讨论区响应缺少 result，顶层键=${data.keys}")

        val topics = result.arr("topics")?.mapNotNull { elem ->
            try {
                val obj = elem.jsonObject
                extractForumTopic(obj, categoryId)
            } catch (e: Exception) {
                Log.w(TAG, "getForumCategoryTopics: skip bad topic", e)
                null
            }
        }.orEmpty()

        return LmsForumCategoryResult(
            page = result.get("page").safeInt(page),
            pageSize = result.get("page_size").safeInt(10),
            pages = result.get("pages").safeInt(1),
            total = result.get("total").safeInt(topics.size),
            topics = topics
        )
    }

    /**
     * 获取帖子的回复列表
     * URL: /api/forum/topics/{topicId}/replies
     */
    suspend fun getTopicReplies(topicId: Int): List<LmsForumReply> {
        val data = requireJson(authenticatedRequest("$baseUrl/api/forum/topics/$topicId/replies").get().build())
        val result = data.arr("result") ?: throw LmsBadResponse("回复列表响应缺少 result，顶层键=${data.keys}")
        return result.mapNotNull { elem ->
            try {
                val obj = elem.jsonObject
                extractForumReply(obj, topicId)
            } catch (e: Exception) {
                Log.w(TAG, "getTopicReplies: skip bad reply", e)
                null
            }
        }
    }

    // ── 内部方法 ──────────────────────

    private suspend fun injectMarkedAttachments(sub: LmsSubmissionItem): LmsSubmissionItem {
        if (sub.uploads.isEmpty()) return sub
        return try {
            val data = getJson("$baseUrl/api/submissions/${sub.id}/marked_attachments") ?: return sub
            val rules = data.get("rules").safeArray()
            if (rules.isEmpty()) return sub
            val nameToUrl = mutableMapOf<String, String>()
            for (rule in rules) {
                val r = rule.safeObject() ?: continue
                val name = (r.get("origin_upload_name").safeStringOrNull()
                    ?: r.get("origin_name").safeStringOrNull()
                    ?: r.get("name").safeStringOrNull())?.trim() ?: continue
                val url = (r.get("marked_attachment_url").safeStringOrNull()
                    ?: r.get("attachment_url").safeStringOrNull()
                    ?: r.get("url").safeStringOrNull())?.trim() ?: continue
                if (name.isNotEmpty() && url.isNotEmpty()) nameToUrl[name.lowercase()] = url
            }
            if (nameToUrl.isEmpty()) return sub
            val enriched = sub.uploads.map { upload ->
                val attachUrl = nameToUrl[upload.name.lowercase()]
                if (attachUrl != null) upload.copy(attachmentUrl = attachUrl) else upload
            }
            sub.copy(uploads = enriched)
        } catch (e: Exception) {
            Log.w(TAG, "injectMarkedAttachments: failed for submission ${sub.id}", e)
            sub
        }
    }

    /**
     * 官方下载就是 GET /api/uploads/{id}/blob。
     * 活动未结束时 200 或 302 到 media.xjtu.edu.cn（带 timestamp/token）；
     * 已结束时学堂直接 403。不要再换别的 URL。
     */
    suspend fun downloadToStream(url: String, outputStream: java.io.OutputStream): Boolean {
        return pullToStream(url, outputStream) == LmsDownloadResult.Ok
    }

    suspend fun downloadUpload(upload: LmsUpload, outputStream: java.io.OutputStream): LmsDownloadResult {
        val url = blobUrl(upload) ?: upload.attachmentUrl.takeIf { it.isNotBlank() }
        if (url.isNullOrBlank()) return LmsDownloadResult.Failed
        return pullToStream(url, outputStream)
    }

    suspend fun downloadBytes(url: String): ByteArray? = pullToBytes(url)

    suspend fun downloadUploadBytes(upload: LmsUpload): ByteArray? {
        // 没有 blob 地址时按旧顺序退到附件/预览地址（id ≤ 0 只有 previewUrl 的那类）
        val url = blobUrl(upload) ?: upload.attachmentUrl.ifBlank { upload.previewUrl }.ifBlank { return null }
        return pullToBytes(url)
    }

    private fun blobUrl(upload: LmsUpload): String? = when {
        upload.downloadUrl.isNotBlank() -> upload.downloadUrl
        upload.id > 0 -> "$baseUrl/api/uploads/${upload.id}/blob"
        else -> null
    }

    private suspend fun pullToStream(url: String, outputStream: java.io.OutputStream): LmsDownloadResult {
        return try {
            val resp = site.executeWithReAuth(authenticatedRequest(url).get().build())
            resp.use { r ->
                when {
                    r.code == 403 -> {
                        Log.w(TAG, "download $url → 403")
                        LmsDownloadResult.Forbidden
                    }
                    !r.isSuccessful -> {
                        Log.w(TAG, "download $url → HTTP ${r.code}")
                        LmsDownloadResult.Failed
                    }
                    else -> {
                        r.body?.byteStream()?.use { it.copyTo(outputStream) }
                            ?: return LmsDownloadResult.Failed
                        LmsDownloadResult.Ok
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "downloadToStream failed: $url", e)
            LmsDownloadResult.Failed
        }
    }

    private suspend fun pullToBytes(url: String): ByteArray? {
        return try {
            val resp = site.executeWithReAuth(authenticatedRequest(url).get().build())
            resp.use { r ->
                if (!r.isSuccessful) {
                    Log.w(TAG, "downloadBytes $url → HTTP ${r.code}")
                    return null
                }
                r.body?.bytes()
            }
        } catch (e: Exception) {
            Log.e(TAG, "downloadBytes failed: $url", e)
            null
        }
    }

    private suspend fun getIndexPage(): String {
        val req = authenticatedRequest("$baseUrl/user/index").get().build()
        val resp = site.executeWithReAuth(req)
        return resp.body?.use { it.string() } ?: ""
    }

    /** 学堂回了错误状态码或不是 JSON 对象的东西（错误页、登录页）。 */
    private class LmsBadResponse(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)

    /**
     * 发请求并要求拿到 JSON 对象：非 2xx、空、解析不了都抛 [LmsBadResponse]（#1008）。
     * 网络异常、会话失效照常往外抛。
     */
    private suspend fun requireJson(req: Request): JsonObject {
        val resp = site.executeWithReAuth(req)
        return resp.use { r ->
            val body = r.body?.string()
            if (!r.isSuccessful) throw LmsBadResponse("思源学堂返回 HTTP ${r.code}")
            if (body.isNullOrBlank()) throw LmsBadResponse("思源学堂返回了空响应")
            try {
                body.safeParseJsonObject()
            } catch (e: Exception) {
                throw LmsBadResponse("思源学堂返回了非预期的数据", e)
            }
        }
    }

    /**
     * 宽松版：状态码不对或不是 JSON 时记日志、返回 null，给「拿不到就算了」的辅助字段用。
     * 网络异常、会话失效、取消照常往外抛。列表类接口用 [requireJson]，别把失败说成「没有」。
     */
    private suspend fun getJson(url: String, headers: Map<String, String>? = null): JsonObject? {
        val builder = authenticatedRequest(url).get()
        headers?.forEach { (k, v) -> builder.header(k, v) }
        return try {
            requireJson(builder.build())
        } catch (e: LmsBadResponse) {
            Log.e(TAG, "getJson: ${e.message} for $url", e)
            null
        }
    }

    /** 学习记录接口还可能返回数组或布尔值。只允许访问当前学堂内的 API。 */
    internal suspend fun learningJson(path: String): JsonElement {
        require(path.startsWith("/api/"))
        val req = authenticatedRequest("$baseUrl$path").get().build()
        return site.executeWithReAuth(req).use { response ->
            if (!response.isSuccessful) throw LmsBadResponse("思源学堂返回 HTTP ${response.code}")
            val body = response.body?.string() ?: throw LmsBadResponse("思源学堂返回了空响应")
            try {
                com.xjtu.toolbox.util.AppJson.parseToJsonElement(body)
            } catch (e: IllegalArgumentException) {
                throw LmsBadResponse("思源学堂返回了非预期的数据", e)
            }
        }
    }

    private val EMPTY_JSON_BODY = "".toRequestBody("application/json".toMediaType())

    private fun authenticatedRequest(url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Referer", "$baseUrl/user/courses")
            .header("Accept", "application/json, text/plain, */*")


    // ── 作业提交列表 ──────────────────────

    private suspend fun getSubmissionList(
        activityId: Int,
        userId: Int? = null,
        groupId: Int? = null,
        submitByGroup: Boolean? = null,
        activityDetail: JsonObject? = null
    ): LmsSubmissionListResponse {
        val detail = activityDetail ?: getJson("$baseUrl/api/activities/$activityId")
            ?: throw RuntimeException("获取活动详情失败")

        val isByGroup = submitByGroup ?: detail.get("submit_by_group").safeBoolean()

        val url = if (isByGroup) {
            val gid = groupId ?: detail.get("group_id").safeInt()
            if (gid == 0) throw RuntimeException("小组作业但找不到 group_id")
            "$baseUrl/api/activities/$activityId/groups/$gid/submission_list"
        } else {
            val uid = userId ?: getUserInfo().id
            if (uid == 0) throw RuntimeException("无法获取 user_id")
            "$baseUrl/api/activities/$activityId/students/$uid/submission_list"
        }

        val data = getJson(url) ?: throw RuntimeException("获取提交列表失败")
        return extractSubmissionList(data)
    }

    // ── 课堂回放视频 ──────────────────────

    private suspend fun getLessonPlayerUrl(lessonActivityId: Int): String {
        val data = getJson("$baseUrl/api/lessons/$lessonActivityId/player-url?from_page=course")
            ?: throw RuntimeException("获取播放器 URL 失败")
        return data.get("url").safeStringOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: throw RuntimeException("播放器 URL 为空")
    }

    private suspend fun getLessonPlayerToken(lessonActivityId: Int): String {
        playerTokenCache[lessonActivityId]?.let { return it }
        val playerUrl = getLessonPlayerUrl(lessonActivityId)
        val token = queryParameter(playerUrl, "token")
            ?: throw RuntimeException("没有找到视频的播放凭证，请稍后重试")
        playerTokenCache[lessonActivityId] = token
        return token
    }

    /** 取 URL 的 query 参数值（`android.net.Uri.getQueryParameter` 的等价物，百分号编码照解）。 */
    private fun queryParameter(url: String, name: String): String? {
        val queryStart = url.indexOf('?')
        if (queryStart < 0) return null
        val query = url.substring(queryStart + 1).substringBefore('#')
        val raw = query.split('&').firstOrNull { it.substringBefore('=') == name }
            ?.substringAfter('=', "")
            ?.takeIf { it.isNotEmpty() } ?: return null
        // Uri.getQueryParameter 返回的是解码后的值；解码失败（`%` 凑不齐两位）按原样用
        return decodeUrlComponentOrNull(raw) ?: raw
    }

    private suspend fun exchangeEmbedToken(playerToken: String): String {
        val data = getJson("$rmsBaseUrl/api/v1/auth/embed-token?token=$playerToken")
            ?: throw RuntimeException("embed-token 交换失败")

        // 检查错误
        data.safeObject()?.let { obj ->
            obj.get("error").safeObject()?.let { error ->
                val code = error.get("code").safeInt()
                if (code != 0) {
                    throw RuntimeException("embed-token 交换失败: code=$code, message=${error.get("message").safeStringOrNull()}")
                }
            }
        }

        return data.get("data").safeStringOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: throw RuntimeException("embed-token 返回空 rms_token")
    }

    private suspend fun getLessonRmsToken(lessonActivityId: Int): String {
        rmsTokenCache[lessonActivityId]?.let { return it }
        val playerToken = getLessonPlayerToken(lessonActivityId)
        val rmsToken = exchangeEmbedToken(playerToken)
        rmsTokenCache[lessonActivityId] = rmsToken
        return rmsToken
    }

    private suspend fun getReplayVideos(
        replayCode: String,
        lessonActivityId: Int? = null
    ): List<LmsReplayVideo> {
        replayVideoCache[replayCode]?.let { return it }
        val videos = fetchReplayVideos(replayCode, lessonActivityId)
            // 鉴权类错误多半是凭证过期：作废这节课的凭证重取一次
            ?: lessonActivityId?.let {
                playerTokenCache.remove(it)
                rmsTokenCache.remove(it)
                fetchReplayVideos(replayCode, it)
            }
            ?: return emptyList()
        if (videos.isNotEmpty()) replayVideoCache[replayCode] = videos
        return videos
    }

    /** 拉一次回放列表；接口报错（含凭证失效）返回 null，没有回放返回空列表。 */
    private suspend fun fetchReplayVideos(replayCode: String, lessonActivityId: Int?): List<LmsReplayVideo>? {
        val headers = mutableMapOf<String, String>()
        if (lessonActivityId != null) {
            // 拿不到 token 就别继续了：captures 接口没有 Authorization 会返回鉴权错误，
            // 之前只 warn 然后照发无 token 请求，于是错误被当成"没有回放"，表现为播放失败。
            val rmsToken = getLessonRmsToken(lessonActivityId)
            headers["Authorization"] = "Bearer $rmsToken"
        }

        // lesson_activity_id 必须作为 query 参数带上，上游同样传了这个参数
        val url = buildString {
            append("$rmsBaseUrl/api/embed/lesson-activities/captures/$replayCode")
            if (lessonActivityId != null) append("?lesson_activity_id=$lessonActivityId")
        }
        val data = getJson(url, headers) ?: return null

        // 检查错误
        data.get("error").safeObject()?.let { error ->
            val code = error.get("code").safeInt()
            if (code != 0) {
                Log.w(TAG, "getReplayVideos: error code=$code, message=${error.get("message").safeStringOrNull()}")
                return null
            }
        }

        var videosArray = data.get("lesson_videos").safeArray()
        if (videosArray.size == 0) {
            // 尝试嵌套结构
            data.get("data").safeObject()?.let { inner ->
                videosArray = inner.get("lesson_videos").safeArray()
            }
        }

        val videos = videosArray.mapNotNull { elem ->
            try {
                val obj = elem.jsonObject
                LmsReplayVideo(
                    id = obj.get("id").safeInt(),
                    label = obj.get("label").safeStringOrNull() ?: "",
                    mute = obj.get("mute").safeBoolean(),
                    isBestAudio = obj.get("is_best_audio").safeBoolean(),
                    playType = obj.get("play_type").safeStringOrNull() ?: "",
                    downloadUrl = obj.get("download_url").safeStringOrNull() ?: "",
                    playUrl = obj.get("play_url").safeStringOrNull() ?: "",
                    fileKey = obj.get("file_key").safeStringOrNull() ?: "",
                    size = obj.get("size").safeLong()
                )
            } catch (e: Exception) {
                Log.w(TAG, "getReplayVideos: skip bad video", e)
                null
            }
        }
        return videos
    }

    // ── 数据提取 ──────────────────────────

    internal fun extractCourseSummary(obj: JsonObject): LmsCourseSummary {
        val instructors = obj.get("instructors").safeArray().mapNotNull { elem ->
            elem.safeObject()?.let { LmsInstructor(it.get("id").safeInt(), it.get("name").safeStringOrNull() ?: "") }
        }
        val ay = obj.get("academic_year").safeObject()
        val sem = obj.get("semester").safeObject()
        val dept = obj.get("department").safeObject()
        val attrs = obj.get("course_attributes").safeObject()

        return LmsCourseSummary(
            id = obj.get("id").safeInt(),
            name = obj.get("name").safeStringOrNull() ?: "",
            courseCode = obj.get("course_code").safeStringOrNull() ?: "",
            courseType = obj.get("course_type").safeInt(),
            credit = obj.get("credit").safeStringOrNull() ?: "",
            compulsory = obj.get("compulsory").safeBoolean(),
            startDate = obj.get("start_date").safeStringOrNull(),
            endDate = obj.get("end_date").safeStringOrNull(),
            academicYear = LmsAcademicYear(
                id = ay?.get("id").safeInt() ?: 0,
                code = ay?.get("code").safeStringOrNull() ?: "",
                name = ay?.get("name").safeStringOrNull() ?: "",
                sort = ay?.get("sort").safeInt() ?: 0
            ),
            semester = LmsSemester(
                id = sem?.get("id").safeInt() ?: 0,
                code = sem?.get("code").safeStringOrNull() ?: "",
                name = sem?.get("name").safeStringOrNull(),
                realName = sem?.get("real_name").safeStringOrNull(),
                sort = sem?.get("sort").safeInt() ?: 0
            ),
            department = LmsDepartment(
                id = dept?.get("id").safeInt() ?: 0,
                name = dept?.get("name").safeStringOrNull() ?: ""
            ),
            instructors = instructors,
            courseAttributes = LmsCourseAttributes(
                published = attrs?.get("published").safeBoolean() ?: false,
                studentCount = attrs?.get("student_count").safeInt() ?: 0,
                teachingClassName = attrs?.get("teaching_class_name").safeStringOrNull() ?: ""
            )
        )
    }

    private fun extractActivityBrief(obj: JsonObject): LmsActivity {
        return LmsActivity(
            id = obj.get("id").safeInt(),
            courseId = obj.get("course_id").safeInt(),
            type = LmsActivityType.fromString(obj.get("type").safeStringOrNull() ?: ""),
            typeValue = obj.get("type").safeStringOrNull().orEmpty(),
            title = obj.get("title").safeStringOrNull() ?: "",
            moduleId = obj.get("module_id")?.let { if (it.isNull) null else it.safeInt() },
            startTime = obj.get("start_time").safeStringOrNull(),
            visibleStartAt = obj.get("visible_start_at").safeStringOrNull(),
            endTime = obj.get("end_time").safeStringOrNull(),
            deadline = obj.get("deadline").safeStringOrNull(),
            submitByGroup = obj.get("submit_by_group").safeBoolean(),
            published = obj.get("published").safeBoolean(),
            createdAt = obj.get("created_at").safeStringOrNull() ?: "",
            updatedAt = obj.get("updated_at").safeStringOrNull() ?: "",
            isClosed = obj.get("is_closed").safeBoolean(),
            topicCategoryId = obj.get("topic_category_id")?.safeInt() ?: obj.get("category_id")?.safeInt(),
            topicCount = obj.get("topic_count")?.safeInt() ?: obj.get("forum_count")?.safeInt() ?: 0,
        )
    }

    private suspend fun extractActivityDetail(obj: JsonObject): LmsActivity {
        val typeStr = obj.get("type").safeStringOrNull() ?: ""
        val type = LmsActivityType.fromString(typeStr)
        val dataObj = obj.get("data").safeObject()
        val lessonResource = obj.get("lesson_resource").safeObject()
        val lessonProperties = lessonResource?.get("properties").safeObject()

        val activityId = obj.get("id").safeInt()
        val courseId = obj.get("course_id").safeInt()
        val uploads = obj.get("uploads").safeArray().mapNotNull { elem ->
            try { extractUpload(elem.jsonObject, baseUrl).copy(activityId = activityId, courseId = courseId) } catch (_: Exception) { null }
        }

        // 正文：作业/课件在 description，页面型在 content（见 lmsActivityBody）
        val body = lmsActivityBody(dataObj)

        val common = LmsActivity(
            id = activityId,
            courseId = courseId,
            type = type,
            title = obj.get("title").safeStringOrNull() ?: "",
            description = body,
            moduleId = obj.get("module_id")?.let { if (it.isNull) null else it.safeInt() },
            startTime = obj.get("start_time").safeStringOrNull(),
            visibleStartAt = obj.get("visible_start_at").safeStringOrNull(),
            endTime = obj.get("end_time").safeStringOrNull(),
            published = obj.get("published").safeBoolean(),
            createdAt = obj.get("created_at").safeStringOrNull() ?: "",
            updatedAt = obj.get("updated_at").safeStringOrNull() ?: "",
            uploads = uploads,
            isClosed = obj.get("is_closed").safeBoolean(),
            topicCategoryId = obj.get("topic_category_id")?.safeInt()
                ?: obj.get("category_id")?.safeInt()
                ?: dataObj?.get("category_id")?.safeInt(),
            topicCount = obj.get("topic_count")?.safeInt() ?: obj.get("forum_count")?.safeInt() ?: 0,
        )

        return when (type) {
            LmsActivityType.HOMEWORK -> common.copy(
                submitByGroup = obj.get("submit_by_group").safeBoolean(),
                groupId = obj.get("group_id")?.let { if (it.isNull) null else it.safeInt() },
                groupSetName = obj.get("group_set_name").safeStringOrNull(),
                userSubmitCount = obj.get("user_submit_count").safeInt(),
                averageScore = obj.get("average_score")?.let { if (it.isNull) null else it.doubleValue },
                highestScore = obj.get("highest_score")?.let { if (it.isNull) null else it.doubleValue },
                lowestScore = obj.get("lowest_score")?.let { if (it.isNull) null else it.doubleValue },
                hasScoreCount = obj.get("has_score_count")?.let { if (it.isNull) null else it.safeInt() },
                // deadline 不在这里读：详情接口不返回它，由 mergeBrief 从列表并进来（见 LmsModels）
                submitTimes = dataObj?.get("submit_times")?.let { if (it.isNull) null else it.safeInt() },
                nonSubmitTimes = obj.get("non_submit_times").safeBoolean(),
            )

            // 正文已经在 common 里取好（description ?: content）
            LmsActivityType.MATERIAL -> common

            LmsActivityType.LESSON -> {
                // 提取 replay_code（多处备选）
                var replayCode: String? = obj.get("replay_code").safeStringOrNull()?.takeIf { it.isNotEmpty() }
                if (replayCode == null) {
                    replayCode = lessonProperties?.get("replay_code").safeStringOrNull()?.takeIf { it.isNotEmpty() }
                }
                if (replayCode == null) {
                    replayCode = dataObj?.get("external_live_detail").safeObject()
                        ?.get("replay_id").safeStringOrNull()?.takeIf { it.isNotEmpty() }
                }

                // 获取回放视频
                val lessonActivityId = obj.get("id").safeInt()
                var replayVideos = emptyList<LmsReplayVideo>()
                var replayDownloadUrls = emptyList<String>()

                if (replayCode != null) {
                    try {
                        replayVideos = getReplayVideos(replayCode, lessonActivityId)
                        replayDownloadUrls = replayVideos.mapNotNull { it.downloadUrl.takeIf { url -> url.isNotEmpty() } }
                    } catch (e: Exception) {
                        Log.w(TAG, "extractActivityDetail: failed to get replay videos for $lessonActivityId", e)
                    }
                }

                common.copy(
                    replayCode = replayCode,
                    lessonStart = dataObj?.get("lesson_start").safeStringOrNull(),
                    lessonEnd = dataObj?.get("lesson_end").safeStringOrNull(),
                    replayVideos = replayVideos,
                    replayDownloadUrls = replayDownloadUrls,
                    replayVideoCount = replayVideos.size
                )
            }

            LmsActivityType.LECTURE_LIVE -> {
                val external = dataObj?.get("external_live_detail").safeObject()

                // 解析教室信息（room 是 JSON 对象）
                val roomObj = external?.get("room").safeObject()
                val roomName = roomObj?.get("room_name").safeStringOrNull()
                val roomCode = roomObj?.get("room_code").safeStringOrNull()

                // 解析教师名单
                val instructorNames = external?.get("instructor_names").safeArray()
                    ?.mapNotNull { it.safeStringOrNull() } ?: emptyList()

                // 解析 HLS 直播流（多机位）
                val streams = external?.get("streams").safeArray()?.mapNotNull { elem ->
                    try {
                        val s = elem.jsonObject
                        LmsLiveStream(
                            label = s.get("label").safeStringOrNull() ?: "",
                            src = s.get("src").safeStringOrNull()
                                ?: s.get("stream_url").safeStringOrNull() ?: "",
                            mute = s.get("mute").safeBoolean() || s.get("muted").safeBoolean(),
                            type = s.get("type").safeStringOrNull() ?: "application/x-mpegURL"
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "extractActivityDetail: skip bad stream", e)
                        null
                    }
                }?.filter { it.src.isNotEmpty() } ?: emptyList()

                // 解析录播回放视频。新站的条目只有 camera_id / camera_type / url / media_protocol / mute：
                // url 是 rms 的 preview 地址（自带 previewToken，302 到 mp4），网页就拿它直接播
                val replayVideosArr = external?.get("replay_videos").safeArray()
                val liveReplayVideos = replayVideosArr?.mapNotNull { elem ->
                    try {
                        val v = elem.jsonObject
                        val url = v.get("url").safeStringOrNull()
                        LmsReplayVideo(
                            id = v.get("id").safeInt().takeIf { it > 0 } ?: v.get("camera_id").safeInt(),
                            label = v.get("label").safeStringOrNull()
                                ?: v.get("camera_type").safeStringOrNull() ?: "",
                            mute = v.get("mute").safeBoolean() || v.get("mute").safeInt() == 1,
                            isBestAudio = v.get("is_best_audio").safeBoolean(),
                            playType = v.get("play_type").safeStringOrNull() ?: v.get("media_protocol").safeStringOrNull() ?: "",
                            // 新站只给预览 url（302 到 mp4）：它就是单文件，下载器带上学堂的 Origin / Referer 就能下
                            //（见 lmsVideoRequestHeaders）。是 m3u8 时由 fileDownloadUrl 排除
                            downloadUrl = v.get("download_url").safeStringOrNull()?.takeIf { it.isNotBlank() } ?: url.orEmpty(),
                            playUrl = v.get("play_url").safeStringOrNull()?.takeIf { it.isNotBlank() } ?: url.orEmpty(),
                            fileKey = v.get("file_key").safeStringOrNull() ?: "",
                            size = v.get("size").safeLong()
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "extractActivityDetail: skip bad live replay video", e)
                        null
                    }
                } ?: emptyList()

                // 如果有 replay_id 且 replay_videos 为空，尝试通过 RMS 获取回放
                val replayId = external?.get("replay_id")?.let {
                    if (it.isNull) null
                    else it.safeStringOrNull()?.takeIf { s -> s.isNotEmpty() }
                        ?: it.safeInt().takeIf { i -> i > 0 }?.toString()
                }
                val finalReplayVideos = if (liveReplayVideos.isEmpty() && replayId != null) {
                    try {
                        getReplayVideos(replayId, common.id)
                    } catch (e: Exception) {
                        Log.w(TAG, "extractActivityDetail: failed to get RMS replay videos for LECTURE_LIVE", e)
                        emptyList()
                    }
                } else liveReplayVideos

                common.copy(
                    replayCode = replayId,
                    liveRoomName = roomName,
                    liveRoomCode = roomCode,
                    liveStatus = external?.get("status").safeStringOrNull(),
                    liveInstructorNames = instructorNames,
                    liveStreams = streams,
                    liveReplayVideos = finalReplayVideos,
                    externalLiveId = external?.get("id").safeInt(),
                    viewLive = external?.get("view_live").safeBoolean(),
                    viewRecord = external?.get("view_record").safeBoolean()
                )
            }

            else -> common
        }
    }

    private fun extractSubmissionList(data: JsonObject): LmsSubmissionListResponse {
        val items = data.get("list").safeArray().mapNotNull { elem ->
            try {
                val obj = elem.jsonObject
                val uploads = obj.get("uploads").safeArray().mapNotNull { u ->
                    try { extractUpload(u.jsonObject, baseUrl) } catch (_: Exception) { null }
                }
                val createdBy = obj.get("created_by").safeObject()
                val sc = obj.get("submission_correct").safeObject()
                val scUploads = sc?.get("uploads").safeArray()?.mapNotNull { u ->
                    try { extractUpload(u.jsonObject, baseUrl) } catch (_: Exception) { null }
                } ?: emptyList()

                LmsSubmissionItem(
                    id = obj.get("id").safeInt(),
                    activityId = obj.get("activity_id").safeInt(),
                    studentId = obj.get("student_id").safeInt(),
                    groupId = obj.get("group_id").safeInt(),
                    canRetract = obj.get("can_retract").safeBoolean(),
                    comment = obj.get("comment").safeStringOrNull() ?: "",
                    createdAt = obj.get("created_at").safeStringOrNull(),
                    createdBy = LmsSubmissionCreator(
                        id = createdBy?.get("id").safeInt() ?: 0,
                        name = createdBy?.get("name").safeStringOrNull() ?: "",
                        userNo = (createdBy?.get("user_no").safeStringOrNull() ?: createdBy?.get("userNo").safeStringOrNull()) ?: ""
                    ),
                    instructorComment = obj.get("instructor_comment").safeStringOrNull() ?: "",
                    isLatestVersion = obj.get("is_latest_version").safeBoolean(),
                    isResubmitted = obj.get("is_resubmitted").safeBoolean(),
                    isRedo = obj.get("is_redo").safeBoolean(),
                    mode = obj.get("mode").safeStringOrNull() ?: "",
                    status = obj.get("status").safeStringOrNull() ?: "",
                    isDraft = obj.get("is_draft").safeBoolean(),
                    score = obj.get("score").safeStringOrNull(),
                    finalScore = obj.get("final_score").safeStringOrNull(),
                    scoreAt = obj.get("score_at").safeStringOrNull(),
                    submittedAt = obj.get("submitted_at").safeStringOrNull(),
                    submitByInstructor = obj.get("submit_by_instructor").safeBoolean(),
                    submissionCorrect = LmsSubmissionCorrect(
                        id = sc?.get("id").safeInt() ?: 0,
                        comment = sc?.get("comment").safeStringOrNull() ?: "",
                        instructorScore = sc?.get("instructor_score").safeStringOrNull(),
                        score = sc?.get("score").safeStringOrNull(),
                        updatedAt = sc?.get("updated_at").safeStringOrNull() ?: "",
                        uploads = scUploads
                    ),
                    updatedAt = obj.get("updated_at").safeStringOrNull(),
                    content = obj.get("content").safeStringOrNull() ?: "",
                    uploads = uploads
                )
            } catch (e: Exception) {
                Log.w(TAG, "extractSubmissionList: skip bad item", e)
                null
            }
        }

        val topUploads = data.get("uploads").safeArray().mapNotNull { u ->
            try { extractUpload(u.jsonObject, baseUrl) } catch (_: Exception) { null }
        }

        return LmsSubmissionListResponse(list = items, uploads = topUploads)
    }

    // ── JavaScript 解析工具 ──────────────

    /**
     * 从 HTML 页面中提取 globalData 的 JS 对象块
     * 例如: user: { id: 123, name: "张三" }, dept: { ... }
     */
    private fun extractJsBlock(page: String, key: String, nextKey: String): String {
        val pattern = Regex(
            """${Regex.escape(key)}\s*:\s*\{(?<body>.*?)\}\s*,\s*${Regex.escape(nextKey)}\s*:""",
            RegexOption.DOT_MATCHES_ALL
        )
        return pattern.find(page)?.groups?.get("body")?.value ?: ""
    }

    /**
     * 从 JS 对象块中提取键值对
     */
    private fun extractJsKeyValue(block: String, key: String): String? {
        if (block.isEmpty()) return null
        val pattern = Regex(
            """${Regex.escape(key)}\s*:\s*(?<value>"(?:\\.|[^"])*"|true|false|null|None|-?\d+(?:\.\d+)?)"""
        )
        val match = pattern.find(block) ?: return null
        return parseJsScalar(match.groups["value"]!!.value)
    }

    private fun parseJsScalar(raw: String): String? {
        val value = raw.trim()
        if (value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length - 1)
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
        }
        if (value == "null" || value == "None") return null
        return value  // true/false/numbers as string
    }
}

/** 回放列表与播放凭证的有效期：签名地址和凭证都会过期，十分钟内复用，之后重取。 */
private const val REPLAY_CACHE_MS = 10 * 60 * 1000L

/** 带有效期的并发缓存：过期的条目读时当作不存在。 */
private class ExpiringCache<K : Any, V : Any>(private val ttlMs: Long) {
    private class Entry<V>(val value: V, val at: Long)
    private val map = java.util.concurrent.ConcurrentHashMap<K, Entry<V>>()

    operator fun get(key: K): V? {
        val e = map[key] ?: return null
        if (System.currentTimeMillis() - e.at > ttlMs) {
            map.remove(key, e)
            return null
        }
        return e.value
    }

    operator fun set(key: K, value: V) {
        map[key] = Entry(value, System.currentTimeMillis())
    }

    fun remove(key: K) {
        map.remove(key)
    }
}


/** 讨论区一条主题的解析（公开给单测；`LmsApi.getForumTopics` 用它）。 */
internal fun extractForumTopic(obj: JsonObject, categoryId: Int, baseUrl: String = LmsLogin.BASE_URL): LmsForumTopic {
    val createdByObj = obj.get("created_by").safeObject()
    val enrollments = obj.get("enrollments").safeArray()
    val role = enrollments.firstOrNull()?.safeObject()?.arr("roles")?.firstOrNull()?.safeStringOrNull()
    val uploads = obj.get("uploads").safeArray().mapNotNull { elem ->
        try { extractUpload(elem.jsonObject, baseUrl) } catch (_: Exception) { null }
    }
    val topicId = obj.get("id").safeInt()

    return LmsForumTopic(
        id = topicId,
        categoryId = categoryId,
        title = obj.get("title").safeStringOrNull().orEmpty(),
        content = obj.get("content").safeStringOrNull().orEmpty(),
        createdAt = obj.get("created_at").safeStringOrNull().orEmpty(),
        updatedAt = obj.get("updated_at").safeStringOrNull(),
        createdBy = LmsForumUser(
            id = createdByObj?.get("id").safeInt(),
            name = createdByObj?.get("name").safeStringOrNull().orEmpty(),
            nickname = createdByObj?.get("nickname").safeStringOrNull(),
            userNo = createdByObj?.get("user_no").safeStringOrNull(),
            role = role
        ),
        replyCount = obj.get("reply_count").safeInt(),
        unreadReplyCount = obj.get("unread_reply_count").safeInt(),
        likeCount = obj.get("like_count").safeInt(),
        currentUserLiked = obj.get("current_user_liked").safeBoolean(),
        currentUserRead = obj.get("current_user_read").safeBoolean(),
        isHotTopic = obj.get("is_hot_topic").safeBoolean(),
        isTeacherTop = obj.get("is_teacher_top").safeBoolean(),
        topicToppedSort = obj.get("topic_topped_sort").safeInt(),
        userVisitsNumber = obj.get("user_visits_number").safeInt(),
        uploads = uploads
    )
}

/** 讨论区一条回复（含楼中楼评论）的解析（公开给单测；`LmsApi.getTopicReplies` 用它）。 */
internal fun extractForumReply(obj: JsonObject, topicId: Int, baseUrl: String = LmsLogin.BASE_URL): LmsForumReply {
    val createdByObj = obj.get("created_by").safeObject()
    val comments = obj.arr("comments")?.mapNotNull { elem ->
        try {
            val cObj = elem.jsonObject
            val cCreatedBy = cObj.get("created_by").safeObject()
            LmsForumComment(
                id = cObj.get("id").safeInt(),
                content = cObj.get("content").safeStringOrNull().orEmpty(),
                createdAt = cObj.get("created_at").safeStringOrNull().orEmpty(),
                createdBy = LmsForumUser(
                    id = cCreatedBy?.get("id").safeInt(),
                    name = cCreatedBy?.get("name").safeStringOrNull().orEmpty(),
                    nickname = cCreatedBy?.get("nickname").safeStringOrNull(),
                    userNo = cCreatedBy?.get("user_no").safeStringOrNull()
                ),
                likeCount = cObj.get("like_count").safeInt()
            )
        } catch (_: Exception) { null }
    }.orEmpty()

    return LmsForumReply(
        id = obj.get("id").safeInt(),
        topicId = topicId,
        content = obj.get("content").safeStringOrNull().orEmpty(),
        createdAt = obj.get("created_at").safeStringOrNull().orEmpty(),
        updatedAt = obj.get("updated_at").safeStringOrNull(),
        createdBy = LmsForumUser(
            id = createdByObj?.get("id").safeInt(),
            name = createdByObj?.get("name").safeStringOrNull().orEmpty(),
            nickname = createdByObj?.get("nickname").safeStringOrNull(),
            userNo = createdByObj?.get("user_no").safeStringOrNull()
        ),
        likeCount = obj.get("like_count").safeInt(),
        currentUserLiked = obj.get("current_user_liked").safeBoolean(),
        replyCount = obj.get("reply_count").safeInt(),
        userVisitsNumber = obj.get("user_visits_number").safeInt(),
        comments = comments
    )
}

/** 只接受能按公告列表结构识别的详情，避免错误响应被当成空公告标已读。 */
internal fun extractOrgBulletinDetail(data: JsonObject, id: Int, baseUrl: String): LmsBulletin? {
    if (data.get("id").safeInt() != id || data.get("course_id").safeInt() > 0) return null
    if (data.get("title").safeStringOrNull().isNullOrBlank() || data.get("content").safeStringOrNull() == null) return null
    return extractBulletin(data, 0, baseUrl)
}

internal fun extractNotification(o: JsonObject): LmsNotification {
    val p = o.get("payload").safeObject()
    val type = o.get("type").safeStringOrNull().orEmpty()
    val group = LmsNotificationGroups.of(type)
    fun positiveId(key: String) = p?.get(key)?.safeInt()?.takeIf { it > 0 }
    val courseName = p?.get("course_name").safeStringOrNull().orEmpty()
    // #826 的公告路由以是否有课程名为准，不能仅凭附带的 course_id 改变公告已读接口。
    val courseId = if (group == LmsNotificationGroups.BULLETIN && courseName.isBlank()) 0 else positiveId("course_id") ?: 0
    // payload 可能同时含多种 id。按新站分组决定目标，缺少对应 id 则只打开课程。
    val (activityId, activityType, titleKey) = when (group) {
        LmsNotificationGroups.HOMEWORK -> Triple(positiveId("homework_id"), LmsActivityType.HOMEWORK, "homework_title")
        LmsNotificationGroups.EXAM -> Triple(positiveId("exam_id")?.let(::lmsExamActivityId), LmsActivityType.EXAM, "exam_title")
        LmsNotificationGroups.BULLETIN -> Triple(null, LmsActivityType.UNKNOWN, "bulletin_title")
        else -> Triple(positiveId("activity_id"), LmsActivityType.fromString(p?.get("activity_type").safeStringOrNull().orEmpty()), "activity_title")
    }
    return LmsNotification(
        id = o.get("id").safeStringOrNull().orEmpty(),
        type = type,
        unread = o.get("unread").safeBoolean(),
        timestamp = o.get("timestamp")?.let { runCatching { it.longValue }.getOrNull() } ?: 0,
        courseId = courseId,
        courseName = courseName,
        activityId = activityId,
        activityType = activityType,
        bulletinId = if (group == LmsNotificationGroups.BULLETIN && (courseName.isBlank() || courseId > 0)) positiveId("bulletin_id") else null,
        title = (p?.get(titleKey).safeStringOrNull() ?: p?.get("activity_title").safeStringOrNull()).orEmpty(),
        deadline = p?.get("submit_closed_time").safeStringOrNull() ?: p?.get("deadline").safeStringOrNull() ?: p?.get("end_time").safeStringOrNull(),
        score = p?.get("score")?.takeUnless { it.isNull }?.let { it.safeStringOrNull() },
    )
}

internal fun parseOrgClassifications(data: JsonElement): Map<Int, String> =
    data.safeArray().mapNotNull { item ->
        val obj = item.safeObject() ?: return@mapNotNull null
        val id = obj.get("id").safeInt().takeIf { it > 0 } ?: return@mapNotNull null
        val name = obj.get("name").safeStringOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        id to name
    }.toMap()

/** 仅在公告确有分类标识时请求；不同学校部署的可选字段可能不同。 */
internal suspend fun List<LmsBulletin>.withOrgClassifications(load: suspend () -> Map<Int, String>): List<LmsBulletin> {
    if (none { it.classificationId != null }) return this
    val labels = try {
        load()
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "load org bulletin classifications failed", e)
        return this
    }
    return map { b -> b.classificationId?.let { labels[it] }?.let { b.copy(classificationName = it) } ?: b }
}
