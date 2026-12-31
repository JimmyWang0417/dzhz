// l10n-ignore-file
package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.SilentReAuth
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlinx.io.IOException
import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.SiteReply
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.lms.LMS_API_LOG_TAG as TAG
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// ════════════════════════════════════════
//  LmsApi — 思源学堂 API 封装
// ════════════════════════════════════════

class LmsApi internal constructor(
    private val site: SiteChannel,
    /** 录播服务是另一个站，用它自己的凭证。 */
    private val readReplay: suspend (LmsReplayRequest.Rms) -> JsonObject?,
) {
    constructor(site: SiteChannel) : this(site, { rms ->
        try {
            parseLmsReply(site.read(CasRequest(rms.url, LmsLogin.API_HEADERS + rms.headers)))
        } catch (_: LmsBadResponse) {
            null
        }
    })

    private val baseUrl = LmsLogin.BASE_URL
    private val catalog = LmsCourseCatalog { path -> getJson("$baseUrl/$path") }

    // 缓存
    private var cachedUserInfo: LmsUserInfo? = null
    private val replayApi = LmsReplayApi { request ->
        when (request) {
            is LmsReplayRequest.Player -> getJson(request.url)
            is LmsReplayRequest.Rms -> readReplay(request)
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
        postJson = { path, body -> requireJson("$baseUrl/$path", json = body) },
        invalid = { throw LmsBadResponse(it) },
    )

    suspend fun getMyCourses(): List<LmsCourseSummary> = overview.courses()

    suspend fun getTodos(): List<LmsTodo> = overview.todos()

    /** 获取课程活动列表，区分失败与合法空列表。 */
    suspend fun getCourseActivities(courseId: Int): List<LmsActivity> =
        catalog.activities(courseId) ?: throw LmsBadResponse("课程活动响应不对")

    suspend fun getCourseOutline(courseId: Int): LmsCourseOutline = catalog.outline(courseId)

    suspend fun completedHomework(courseId: Int): Set<Int> =
        catalog.completedHomework(courseId)

    // ── 公告与学堂消息（新站；接口与已读规则见 #826）──────────────

    private val messages = LmsMessageApi(
        read = { path -> requireJson("$baseUrl/$path") },
        user = { getUserInfo().id },
        organization = { getUserInfo().orgId },
        post = { receipt -> postStatus("$baseUrl/${receipt.path}") },
    )

    /** 全校公告的分类名，十五分钟内不重复查。 */
    @Volatile private var classifications: Pair<Long, Map<Int, String>>? = null

    private suspend fun orgClassifications(): Map<Int, String> {
        val now = com.xjtu.toolbox.platform.elapsedRealtimeMs()
        classifications?.let { (at, labels) -> if (now - at < 15 * 60_000L) return labels }
        return parseOrgClassifications(readJsonValue(LmsPath.ORG_BULLETIN_CLASSIFICATIONS)).also { classifications = now to it }
    }

    suspend fun bulletinDetail(id: Int, courseId: Int): LmsBulletin? =
        messages.bulletinDetail(id, courseId, baseUrl)
            ?.let { listOf(it).withOrgClassifications(::orgClassifications).single() }
    suspend fun getOrgBulletins(page: Int = 1) =
        messages.bulletins(true, page).withOrgClassifications(::orgClassifications)
    suspend fun getAllCourseBulletins(page: Int = 1) = messages.bulletins(false, page)
    suspend fun unreadBulletinIds(org: Boolean) = messages.unreadBulletinIds(org)
    suspend fun markBulletinRead(bulletin: LmsBulletin) = messages.markBulletinRead(bulletin)
    suspend fun getNotifications(offset: Int = 0, limit: Int = LMS_MESSAGE_PAGE_SIZE, enabled: () -> Boolean = { true }) =
        messages.notifications(offset, limit, enabled)
    suspend fun unreadNotificationCount() = messages.unreadNotificationCount()
    suspend fun markNotificationsRead(types: Collection<String> = LMS_NOTIFICATION_TYPES) =
        messages.markNotificationsRead(types)

    /** 无请求体的 POST，只要状态码。目前只用来标已读，重复一次结果一样，重登后可以再发。 */
    private suspend fun postStatus(url: String): Int =
        withContext(SilentReAuth()) { // 顺手标的，不为它弹验证码
            site.send(CasRequest(url, LmsLogin.API_HEADERS, form = emptyList()), SiteCall.REPEATABLE).code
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
        read = { path -> requireJson("$baseUrl/$path") },
        currentUser = { getUserInfo().id },
        replays = replayApi::videos,
        baseUrl = baseUrl,
    )

    suspend fun getUserSubmitCount(activityId: Int): Int = activities.submitCount(activityId)

    suspend fun getForumCategoryTopics(categoryId: Int, page: Int = 1) = messages.forumCategoryTopics(categoryId, page)
    suspend fun getTopicReplies(topicId: Int) = messages.forumTopicReplies(topicId)

    // ── 内部方法 ──────────────────────

    private suspend fun getIndexPage(): String =
        site.read(CasRequest("$baseUrl/${LmsIndexProfile.PATH}", LmsLogin.API_HEADERS)).text

    /** 网络异常、会话失效照常往外抛；其余见 [parseLmsReply]。 */
    private suspend fun requireJson(url: String, json: String? = null): JsonObject =
        parseLmsReply(site.read(CasRequest(url, LmsLogin.API_HEADERS, json = json)))

    /**
     * 宽松版：状态码不对或不是 JSON 时记日志、返回 null，给「拿不到就算了」的辅助字段用。
     * 网络异常、会话失效、取消照常往外抛。列表类接口用 [requireJson]，别把失败说成「没有」。
     */
    private suspend fun getJson(url: String): JsonObject? = try {
        requireJson(url)
    } catch (e: LmsBadResponse) {
        Log.e(TAG, "getJson: ${e.message} for $url", e)
        null
    }

    internal suspend fun readJsonValue(path: String): JsonElement {
        val reply = site.read(CasRequest("$baseUrl/$path", LmsLogin.API_HEADERS))
        if (!reply.isSuccessful) throw LmsBadResponse("思源学堂返回 HTTP ${reply.code}")
        return parseLmsValue(reply.text, expired = { throw LmsBadResponse("思源学堂登录态已失效") }) { throw LmsBadResponse(it) }
    }

    /** 数字签到只发一次：重复提交会占用次数，登录失效也交回页面由用户再点。 */
    internal suspend fun putRollcallAnswer(id: Int, json: String): Pair<Int, String> {
        require(id > 0)
        val request = CasRequest("$baseUrl/${LmsPath.ANSWER_NUMBER_ROLLCALL.path(id)}", LmsLogin.API_HEADERS, json = json)
        return site.send(request, SiteCall.SUBMIT, method = "PUT").let { it.code to it.text }
    }
}

/** 学堂回了错误状态码或不是 JSON 的东西（错误页、登录页）。 */
private class LmsBadResponse(message: String) : IOException(message)

/** 要求拿到 JSON 对象：非 2xx、空、解析不了都抛 [LmsBadResponse]（#1008）。 */
private fun parseLmsReply(reply: SiteReply): JsonObject {
    if (!reply.isSuccessful) throw LmsBadResponse("思源学堂返回 HTTP ${reply.code}")
    return parseLmsResponse(reply.text, expired = { throw LmsBadResponse("思源学堂登录态已失效") }) { throw LmsBadResponse(it) }
}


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
