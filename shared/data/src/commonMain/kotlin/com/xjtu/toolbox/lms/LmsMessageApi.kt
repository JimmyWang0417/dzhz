// l10n-ignore-file
package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** 公告列表的查询条件，照新站公告页。 */
private const val BULLETIN_CONDITIONS = """{"start_date":null,"end_date":null,"keyword":""}"""

/** 学生能收到的学堂消息类型（消息接口要客户端点名），分组见 [LmsNotificationGroups]。 */
internal val LMS_NOTIFICATION_TYPES = LmsNotificationGroups.ALL.flatMap { it.types }
internal val LMS_NON_DEADLINE_TYPES = LMS_NOTIFICATION_TYPES.filterNot { it == "homework_expiring" }

internal class LmsMessageApi(
    private val read: suspend (String) -> JsonObject,
    private val user: suspend () -> Int?,
    private val organization: suspend () -> Int?,
    private val post: suspend (Receipt) -> Int,
) {
    internal sealed interface Receipt { val path: String }
    private class Read(override val path: String) : Receipt

    suspend fun courseBulletins(courseId: Int) =
        read(LmsPath.BULLETINS.path(courseId)).requireArr("bulletins").mapNotNull { it.safeObject()?.let { row -> extractBulletin(row, courseId) } }

    /** 详情查询仅做只读拉取；何时发送已读回执由共享页面决定。 */
    suspend fun bulletinDetail(id: Int, courseId: Int, baseUrl: String = LMS_SITE_URL): LmsBulletin? {
        if (id <= 0 || courseId < 0) return null
        return if (courseId > 0) courseBulletinDetail(id, courseId, baseUrl)
        else orgBulletinDetail(id, baseUrl)
    }

    private suspend fun courseBulletinDetail(id: Int, courseId: Int, baseUrl: String): LmsBulletin? =
        read(LmsPath.BULLETINS.path(courseId)).requireArr("bulletins").firstNotNullOfOrNull { item ->
            val row = item.safeObject() ?: return@firstNotNullOfOrNull null
            if (row["id"].safeIntOrNull() != id || (!row["course_id"].isNull && row["course_id"].safeIntOrNull() != courseId)) null
            else extractBulletin(row, courseId, baseUrl)
        }

    private suspend fun orgBulletinDetail(id: Int, baseUrl: String): LmsBulletin? {
        val row = read(LmsPath.ORG_BULLETIN_DETAIL.path(id))
        val wrongCourse = "course_id" in row && !row["course_id"].isNull && row["course_id"].safeIntOrNull() != 0
        if (row["id"].safeIntOrNull() != id || wrongCourse || row["title"].safeStringOrNull().isNullOrBlank()) {
            return null
        }
        if (row["content"].safeStringOrNull() == null) return null
        return extractBulletin(row, 0, baseUrl)
    }

    private fun bulletinPath(org: Boolean) = if (org) LmsPath.ORG_BULLETINS else LmsPath.COURSE_BULLETINS

    suspend fun bulletins(org: Boolean, page: Int): List<LmsBulletin> {
        val conditions = encodeUrlComponent(BULLETIN_CONDITIONS)
        val path = "${bulletinPath(org)}?page=$page&page_size=$LMS_MESSAGE_PAGE_SIZE&conditions=$conditions"
        return read(path).requireArr("bulletins").map {
            val row = it.jsonObject
            val courseId = if (org) 0 else row["course_id"].safeInt()
            // 0 代表全校公告：课程公告缺编号时混进去，会把同号的全校公告标成已读
            check(org || courseId > 0) { "课程公告缺少有效的课程编号" }
            extractBulletin(row, courseId)
        }
    }

    suspend fun unreadBulletinIds(org: Boolean): Set<Int> {
        val filter = encodeUrlComponent("""{"unread":true}""")
        return read("${bulletinPath(org)}?fields=id&conditions=$filter").requireArr("bulletins")
            .mapNotNullTo(mutableSetOf()) { it.safeObject()?.get("id").safeIntOrNull() }
    }

    private suspend fun requireUserId() = user()?.takeIf { it > 0 } ?: error("无法获取学堂用户信息")

    private fun notificationsPath(uid: Int, path: LmsPath, types: Collection<String> = LMS_NOTIFICATION_TYPES): String {
        val filters = types.joinToString("&") { "${LmsPath.TYPES}=" + encodeUrlComponent(it) }
        return "${path.path(uid)}?$filters"
    }

    /** 仅共享 UI 打开公告或主动点击全部已读时发出。 */
    suspend fun markBulletinRead(bulletin: LmsBulletin): Boolean {
        if (bulletin.id <= 0 || bulletin.courseId < 0) return false
        val path = if (bulletin.courseId == 0) {
            LmsPath.READ_ORG.path(bulletin.id)
        } else {
            // 机构编号拿不到时是 0，照样发给学堂，由它决定认不认
            val org = organization() ?: return false
            "${LmsPath.READ_COURSE.path(bulletin.id)}?${LmsPath.ORG_ID}=$org"
        }
        return post(Read(path)) in 200..299
    }

    suspend fun markNotificationsRead(types: Collection<String> = LMS_NOTIFICATION_TYPES): Boolean {
        if (types.isEmpty()) return false
        return post(Read(notificationsPath(requireUserId(), LmsPath.READ_NOTIFICATIONS, types))) in 200..299
    }

    suspend fun notifications(
        offset: Int,
        limit: Int = LMS_MESSAGE_PAGE_SIZE,
        enabled: () -> Boolean = { true },
    ): List<LmsNotification> {
        if (!enabled()) return emptyList()
        val userId = requireUserId()
        if (!enabled()) return emptyList()
        val path = notificationsPath(userId, LmsPath.NOTIFICATIONS) +
            "&limit=$limit&offset=$offset&additionalFields=total_count&removed=only_mobile"
        return read(path).requireArr("notifications").mapNotNull { it.safeObject()?.let(::extractNotification) }
    }

    suspend fun unreadNotificationCount(): Int =
        read(notificationsPath(requireUserId(), LmsPath.UNREAD))["unread_count"].safeIntOrNull() ?: error("无法获取未读消息数")

    suspend fun forumCategoryTopics(categoryId: Int, page: Int): LmsForumCategoryResult {
        val filter = encodeUrlComponent("""{"topic_sort_by":{"predicate":"lastUpdatedDate","reverse":true}}""")
        val fields = "id,title,created_by(id,name,nickname,comment),group_id,created_at,updated_at,content," +
            "read_replies(reply_id),reply_count,unread_reply_count,like_count,current_user_read,current_user_liked," +
            "in_common_category,enrollments(roles,aliases),has_matched_replies,uploads"
        val data = read("${LmsPath.CATEGORY.path(categoryId)}?conditions=$filter&fields=$fields&page=$page").requireObj("result")
        val topics = data.requireArr("topics").mapNotNull { it.safeObject()?.let { row -> extractForumTopic(row, categoryId) } }
        return LmsForumCategoryResult(data["page"].safeInt(page), data["page_size"].safeInt(10),
            data["pages"].safeInt(1), data["total"].safeInt(topics.size), topics)
    }

    suspend fun forumTopicReplies(topicId: Int) =
        read(LmsPath.REPLIES.path(topicId)).requireArr("result").mapNotNull { it.safeObject()?.let { row -> extractForumReply(row, topicId) } }
}
