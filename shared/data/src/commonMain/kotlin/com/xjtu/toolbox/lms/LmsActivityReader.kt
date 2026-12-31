// l10n-ignore-file
package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.util.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** 学堂活动详情与提交记录。调用方绑定同一会话的用户和回放授权。 */
internal class LmsActivityReader(
    private val read: suspend (String) -> JsonObject,
    private val currentUser: suspend () -> Int?,
    private val replays: suspend (String, Int) -> List<LmsReplayVideo>,
    private val baseUrl: String = LMS_SITE_URL,
) {
    private suspend fun activity(id: Int): JsonObject {
        require(id > 0)
        return read(LmsPath.ACTIVITY.path(id)).also {
            check(it["id"].safeIntOrNull() == id) { "思源学堂未返回对应的活动详情" }
        }
    }

    /** 从没交过的作业可能没有这个字段或为 null，都是 0 次。 */
    suspend fun submitCount(id: Int): Int = activity(id)["user_submit_count"].safeInt()

    suspend fun lessonMetadata(brief: LmsActivity): LmsActivity {
        val row = activity(brief.id)
        val summary = extractActivityBrief(row)
        if (summary.type != LmsActivityType.LESSON && summary.type != LmsActivityType.LECTURE_LIVE) return summary
        return withLmsActivityMedia(summary, row, includeReplayVideos = false, loadReplays = replays).mergeBrief(brief)
    }

    suspend fun detail(id: Int, brief: LmsActivity?): LmsActivity {
        if (brief?.type == LmsActivityType.EXAM) {
            return brief.copy(description = "测试需要在思源学堂网页端作答，这里只显示时间安排。")
        }
        // 随堂测试的编号属于 classroom-exams，请求同号 activities 可能拿到另一项活动。
        if (brief?.type == LmsActivityType.CLASSROOM) return brief
        val row = activity(id)
        val data = row.obj("data")
        val summary = extractActivityBrief(row)
        val detail = summary.copy(
            description = lmsActivityBody(data),
            interactionMaterial = if (summary.type == LmsActivityType.INTERACTION) parseInteractionMaterial(row) else null,
            topicCategoryId = summary.topicCategoryId ?: data?.get("category_id").safeIntOrNull(),
            uploads = row["uploads"].safeArray().mapNotNull { item ->
                try {
                    extractUpload(item.jsonObject, baseUrl).copy(activityId = id, courseId = summary.courseId)
                } catch (_: Exception) {
                    null
                }
            },
        )
        if (detail.type != LmsActivityType.HOMEWORK) {
            return withLmsActivityMedia(detail, row, loadReplays = replays).mergeBrief(brief)
        }
        val homework = detail.copy(
            groupId = row["group_id"].safeIntOrNull(),
            groupSetName = row["group_set_name"].safeStringOrNull(),
            userSubmitCount = row["user_submit_count"].safeInt(),
            averageScore = row["average_score"].safeDoubleOrNull(),
            highestScore = row["highest_score"].safeDoubleOrNull(),
            lowestScore = row["lowest_score"].safeDoubleOrNull(),
            hasScoreCount = row["has_score_count"].safeIntOrNull(),
            submitTimes = data?.get("submit_times").safeIntOrNull(),
            nonSubmitTimes = row["non_submit_times"].safeBoolean(),
        )
        val submissions = try {
            submissions(homework)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AccountSwitchedException) {
            throw e
        } catch (_: Exception) {
            // 未取到和已确认未提交在页面上是两种状态。
            null
        }
        return homework.copy(submissionList = submissions).mergeBrief(brief)
    }

    private suspend fun submissions(activity: LmsActivity): LmsSubmissionListResponse {
        val path = if (activity.submitByGroup) {
            val group = activity.groupId?.takeIf { it > 0 } ?: error("无法确认小组信息")
            LmsPath.GROUP_SUBMISSIONS.path(activity.id, group)
        } else {
            val user = currentUser()?.takeIf { it > 0 } ?: error("无法获取学堂用户信息")
            LmsPath.STUDENT_SUBMISSIONS.path(activity.id, user)
        }
        val data = read(path)
        val list = data.requireArr("list")
        return extractSubmissionList(data, baseUrl).also {
            // 个别记录认不出就略过，一条都认不出才算没拉到
            check(list.isEmpty() || it.list.isNotEmpty()) { "提交记录不完整" }
        }.withMarkedAttachments { id -> read(LmsPath.MARKED.path(id)) }
    }
}
