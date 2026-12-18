package com.xjtu.toolbox.lms

import com.xjtu.toolbox.lms.LMS_API_LOG_TAG as TAG
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeStringOrNull
import com.xjtu.toolbox.util.arr
import kotlinx.serialization.json.jsonObject
import com.xjtu.toolbox.platform.Log
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.util.safeParseJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// ════════════════════════════════════════
//  LmsApi — 思源学堂 API 封装
// ════════════════════════════════════════

class LmsApi(private val site: SiteSession) {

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
        if (cachedUserInfo != null && !refresh) return cachedUserInfo!!

        val page = getIndexPage()
        val info = LmsIndexProfile.parse(page)
        // 2.0 的 /user/index 不一定还是旧版服务端页面，取不到 id 就退到 /api/profile（#826 记的 uid 来源）
        val resolved = if (info.id == 0) {
            getJson("$baseUrl/api/profile")?.let { p ->
                info.copy(id = p.get("id").safeInt(), name = p.get("name").safeStringOrNull() ?: info.name)
            } ?: info
        } else info
        cachedUserInfo = resolved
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
        val data = getJson("$baseUrl/$LMS_TODOS_PATH") ?: throw RuntimeException("获取待办失败")
        return parseLmsTodos(data)
    }

    /** 获取课程活动列表，区分失败与合法空列表。 */
    suspend fun getCourseActivities(courseId: Int): List<LmsActivity> =
        catalog.activities(courseId) ?: throw LmsBadResponse("课程活动响应不对")

    suspend fun getCourseOutline(courseId: Int): LmsCourseOutline = catalog.outline(courseId)

    // ── 公告与学堂消息（新站；接口与已读规则见 #826）──────────────

    private val messages = LmsMessageApi(
        read = { path -> requireJson(authenticatedRequest("$baseUrl/$path").get().build()) },
        user = { getUserInfo().id },
        organization = { getUserInfo().orgId },
        post = { receipt -> postStatus("$baseUrl/${receipt.path}") },
    )

    suspend fun getOrgBulletins(page: Int = 1) = messages.bulletins(true, page)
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

    private val EMPTY_JSON_BODY = "".toRequestBody("application/json".toMediaType())

    private fun authenticatedRequest(url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Referer", "$baseUrl/user/courses")
            .header("Accept", "application/json, text/plain, */*")
}
