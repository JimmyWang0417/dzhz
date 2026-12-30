// l10n-ignore-file
package com.xjtu.toolbox.lms

import com.xjtu.toolbox.lms.LMS_API_LOG_TAG as TAG
import com.xjtu.toolbox.network.cancellingCalls
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.OneShotBody
import com.xjtu.toolbox.auth.SiteSession
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// ════════════════════════════════════════
//  LmsApi — 思源学堂 API 封装
// ════════════════════════════════════════

class LmsApi(private val site: SiteSession) {
    internal val accountEpoch = AccountContext.switchEpoch

    private val baseUrl = LmsLogin.BASE_URL
    private val catalog = LmsCourseCatalog { path -> getJson("$baseUrl/$path") }

    // 缓存
    private var cachedUserInfo: LmsUserInfo? = null
    private val replayApi = LmsReplayApi { request ->
        val builder = authenticatedRequest(request.url).get()
        (request as? LmsReplayRequest.Rms)?.headers?.forEach { (name, value) -> builder.header(name, value) }
        try {
            requireJson(builder.build())
        } catch (_: LmsBadResponse) {
            null
        }
    }

    // ── 公有接口 ──────────────────────────

    /**
     * 获取当前登录用户基本信息
     * 返回值来自 /user/index 页面中的 globalData.user
     */
    suspend fun getUserInfo(refresh: Boolean = false): LmsUserInfo {
        if (!refresh) cachedUserInfo?.let { return it }

        val resolved = LmsIndexProfile.resolve(getIndexPage()) {
            getJson("$baseUrl/${LmsIndexProfile.PROFILE}")
        }
        cachedUserInfo = resolved.takeIf { it.id > 0 }
        return resolved
    }

    private val overview = LmsOverview(
        get = { getJson("$baseUrl/$it") },
        postJson = { path, body ->
            requireJson(authenticatedRequest("$baseUrl/$path").post(body.toRequestBody("application/json".toMediaType())).build())
        },
        invalid = { throw LmsBadResponse(it) },
    )

    suspend fun getMyCourses(): List<LmsCourseSummary> = overview.courses()

    suspend fun getTodos(): List<LmsTodo> = overview.todos()

    /** 获取课程活动列表，区分失败与合法空列表。 */
    suspend fun getCourseActivities(courseId: Int): List<LmsActivity> =
        catalog.activities(courseId) ?: throw LmsBadResponse("课程活动响应不对")

    suspend fun getCourseOutline(courseId: Int): LmsCourseOutline = catalog.outline(courseId)

    suspend fun completedHomework(courseId: Int): Set<Int> =
        cancellingCalls { catalog.completedHomework(courseId) }

    // ── 公告与学堂消息（新站；接口与已读规则见 #826）──────────────

    private val messages = LmsMessageApi(
        read = { path -> requireJson(authenticatedRequest("$baseUrl/$path").get().build()) },
        user = { getUserInfo().id },
        organization = { getUserInfo().orgId },
        post = { receipt -> postStatus("$baseUrl/${receipt.path}") },
    )

    /** 全校公告的分类名，十五分钟内不重复查。 */
    @Volatile private var classifications: Pair<Long, Map<Int, String>>? = null

    private suspend fun orgClassifications(): Map<Int, String> {
        val now = com.xjtu.toolbox.platform.elapsedRealtimeMs()
        classifications?.let { (at, labels) -> if (now - at < 15 * 60_000L) return labels }
        return parseOrgClassifications(readJsonValue(CLASSIFICATIONS)).also { classifications = now to it }
    }

    suspend fun bulletinDetail(id: Int, courseId: Int): LmsBulletin? =
        messages.bulletinDetail(id, courseId, baseUrl)
            ?.let { listOf(it).withOrgClassifications(::orgClassifications).single() }
    suspend fun getOrgBulletins(page: Int = 1) =
        messages.bulletins(true, page).withOrgClassifications(::orgClassifications)
    suspend fun getAllCourseBulletins(page: Int = 1) = messages.bulletins(false, page)
    suspend fun unreadBulletinIds(org: Boolean) = messages.unreadBulletinIds(org)
    suspend fun markBulletinRead(bulletin: LmsBulletin) = messages.markBulletinRead(bulletin)
    suspend fun getNotifications(offset: Int = 0, limit: Int = LMS_MESSAGE_PAGE_SIZE) =
        messages.notifications(offset, limit)
    suspend fun unreadNotificationCount() = messages.unreadNotificationCount()
    suspend fun markNotificationsRead(types: Collection<String> = LMS_NOTIFICATION_TYPES) =
        messages.markNotificationsRead(types)

    /** 无请求体的 POST，只要状态码。 */
    private suspend fun postStatus(url: String): Int {
        val req = authenticatedRequest(url).post("".toRequestBody(null)).build()
        return site.executeWithReAuth(req).use { it.code }
    }

    suspend fun getCourseBulletins(courseId: Int) = messages.courseBulletins(courseId)

    /**
     * 获取活动详细信息
     * - homework 类型自动注入 submissionList
     * - lesson 类型自动注入 replayVideos + replayDownloadUrls
     *
     * [brief] 传列表里那条（[getCourseActivities] 的返回值）：**详情接口不返回 `deadline`**
     * （实测 79 个键里没有，只有列表有），不传就只能退回 `endTime`。
     */
    suspend fun getActivityDetail(activityId: Int, brief: LmsActivity? = null): LmsActivity =
        activities.detail(activityId, brief)

    internal suspend fun getLessonMetadata(brief: LmsActivity): LmsActivity = activities.lessonMetadata(brief)

    private val activities = LmsActivityReader(
        read = { path -> requireJson(authenticatedRequest("$baseUrl/$path").get().build()) },
        currentUser = { getUserInfo().id },
        replays = replayApi::videos,
        baseUrl = baseUrl,
    )

    suspend fun getUserSubmitCount(activityId: Int): Int = activities.submitCount(activityId)

    suspend fun getForumCategoryTopics(categoryId: Int, page: Int = 1) = messages.forumCategoryTopics(categoryId, page)
    suspend fun getTopicReplies(topicId: Int) = messages.forumTopicReplies(topicId)

    // ── 内部方法 ──────────────────────

    /**
     * 官方下载就是 GET /api/uploads/{id}/blob。
     * 活动未结束时 200 或 302 到 media.xjtu.edu.cn（带 timestamp/token）；
     * 已结束时学堂直接 403。不要再换别的 URL。
     */
    suspend fun downloadToStream(url: String, outputStream: java.io.OutputStream): Boolean {
        return pullToStream(url, outputStream) == LmsDownloadResult.Ok
    }

    suspend fun downloadUpload(upload: LmsUpload, outputStream: java.io.OutputStream): LmsDownloadResult {
        val url = lmsUploadContentUrl(upload, allowPreview = false, baseUrl = baseUrl) ?: return LmsDownloadResult.Failed
        return pullToStream(url, outputStream)
    }

    suspend fun downloadBytes(url: String): ByteArray? = pullToBytes(url)

    suspend fun downloadUploadBytes(upload: LmsUpload): ByteArray? {
        val url = lmsUploadContentUrl(upload, allowPreview = true, baseUrl = baseUrl) ?: return null
        return pullToBytes(url)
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
        val req = authenticatedRequest("$baseUrl/${LmsIndexProfile.PATH}").get().build()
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
            parseLmsResponse(body, expired = { throw LmsBadResponse("思源学堂登录态已失效") }) {
                throw LmsBadResponse(it)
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

    internal suspend fun readJsonValue(path: String): kotlinx.serialization.json.JsonElement {
        val req = authenticatedRequest("$baseUrl/$path").get().build()
        return site.executeWithReAuth(req).use { response ->
            if (!response.isSuccessful) throw LmsBadResponse("思源学堂返回 HTTP ${response.code}")
            parseLmsValue(response.body?.string(), expired = { throw LmsBadResponse("思源学堂登录态已失效") }) {
                throw LmsBadResponse(it)
            }
        }
    }

    internal suspend fun putRollcallAnswer(id: Int, json: String): Pair<Int, String> {
        require(id > 0)
        val request = authenticatedRequest("$baseUrl/${LmsPath.ANSWER_NUMBER_ROLLCALL.path(id)}")
            .put(OneShotBody(json.toRequestBody("application/json".toMediaType()))).build()
        return site.executeWithReAuth(
            request, followRedirects = false, accountEpoch = accountEpoch, replayOnAuthFailure = false,
        ).use { it.code to it.body.string() }
    }

    private fun authenticatedRequest(url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .apply { LmsLogin.API_HEADERS.forEach { (name, value) -> header(name, value) } }
}

private const val CLASSIFICATIONS = "api/org-bulletin/classifications"

/** 只接受能按公告列表结构识别的详情，避免错误响应被当成空公告标已读。 */
internal fun extractOrgBulletinDetail(data: JsonObject, id: Int, baseUrl: String): LmsBulletin? {
    if (data.get("id").safeInt() != id || data.get("course_id").safeInt() > 0) return null
    if (data.get("title").safeStringOrNull().isNullOrBlank() || data.get("content").safeStringOrNull() == null) return null
    return extractBulletin(data, 0, baseUrl)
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
