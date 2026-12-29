package com.xjtu.toolbox.lms

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * 思源学堂数据模型
 * 从 XJTUToolBox Python 版 LMSUtil 移植
 *
 * 课程列表和活动列表会落盘（见 [LmsPageCache]），它们用到的类都要 @Serializable。
 */

// ════════════════════════════════════════
//  用户
// ════════════════════════════════════════

@Serializable
data class LmsDepartment(
    val id: Int = 0,
    val name: String = "",
    val code: String = ""
)

data class LmsUserInfo(
    val id: Int = 0,
    val name: String = "",
    val userNo: String = "",
    val orgId: Int = 0,
    val mobile: String = "",
    val orgName: String = "",
    val orgCode: String = "",
    val role: String = "",
    val hasAiAbility: Boolean = false,
    val dept: LmsDepartment = LmsDepartment()
)

// ════════════════════════════════════════
//  课程
// ════════════════════════════════════════

@Serializable
data class LmsAcademicYear(
    val id: Int = 0,
    val code: String = "",
    val name: String = "",
    val sort: Int = 0
)

@Serializable
data class LmsSemester(
    val id: Int = 0,
    val code: String = "",
    val name: String? = null,
    val realName: String? = null,
    val sort: Int = 0
)

@Serializable
data class LmsInstructor(
    val id: Int = 0,
    val name: String = ""
)

@Serializable
data class LmsCourseAttributes(
    val published: Boolean = false,
    val studentCount: Int = 0,
    val teachingClassName: String = ""
)

/**
 * 学堂首页待办（`/api/todos`）的一条。只列没交的；[type] 为 `homework` / `exam`（网页里叫「测试」）
 * / `questionnaire` 等。[endTime] 是 UTC 串，没设截止的为空。
 */
@Serializable
data class LmsTodo(
    val type: String,
    val id: Int,
    val courseId: Int,
    val courseName: String,
    val title: String,
    val endTime: String?,
)

@Serializable
data class LmsCourseSummary(
    val id: Int = 0,
    val name: String = "",
    val courseCode: String = "",
    val courseType: Int = 0,
    val credit: String = "",
    val compulsory: Boolean = false,
    val startDate: String? = null,
    val endDate: String? = null,
    val academicYear: LmsAcademicYear = LmsAcademicYear(),
    val semester: LmsSemester = LmsSemester(),
    val department: LmsDepartment = LmsDepartment(),
    val instructors: List<LmsInstructor> = emptyList(),
    val courseAttributes: LmsCourseAttributes = LmsCourseAttributes()
) {
    /** 从 start_date 推导学期标签 */
    val semesterLabel: String
        get() {
            val sd = startDate ?: return "未知"
            return try {
                val parts = sd.split("-")
                val year = parts[0].toInt()
                val month = parts[1].toInt()
                if (month >= 8) "${year}-${year + 1} 秋" else "${year - 1}-${year} 春"
            } catch (_: Exception) { "未知" }
        }

    /** 教师名列表拼接 */
    val instructorNames: String
        get() = instructors.joinToString(" / ") { it.name }.ifEmpty { "未知" }
}

// ════════════════════════════════════════
//  活动 (Activity)
// ════════════════════════════════════════

/** 活动类型 */
enum class LmsActivityType(val value: String) {
    HOMEWORK("homework"),
    MATERIAL("material"),
    LESSON("lesson"),
    LECTURE_LIVE("lecture_live"),
    /** 页面型内容：课程简介、教学进度、课程考核构成、平时成绩细则 */
    PAGE("page"),
    /** 讨论区 */
    FORUM("forum"),
    /** 问卷 */
    QUESTIONNAIRE("questionnaire"),
    /** 在线视频 */
    ONLINE_VIDEO("online_video"),
    /** 测试（网页上叫「测试」，类型值 exam）。答题只能在网页做，这里只列出和跳转 */
    EXAM("exam"),
    /** 视频中穿插题目的互动教材。 */
    INTERACTION("interaction"),
    /** 随堂测试，和互动教材使用不同的详情及作答接口。 */
    CLASSROOM("classroom"),
    UNKNOWN("unknown");

    companion object {
        fun fromString(s: String): LmsActivityType =
            entries.find { it.value == s } ?: UNKNOWN
    }
}

@Serializable
data class LmsUpload(
    val id: Int = 0,
    val name: String = "",
    val type: String = "",
    /** 字节数；Long：思源上的大附件、回放过 2GB 时 Int 会变成负数。 */
    val size: Long = 0,
    val referenceId: Int = 0,
    val status: String = "",
    val createdAt: String = "",
    val updatedAt: String = "",
    val downloadUrl: String = "",
    val previewUrl: String = "",
    val attachmentUrl: String = "",
    val activityId: Int = 0,
    val courseId: Int = 0,
) {
    /** 人类可读的文件大小 */
    val readableSize: String
        get() = com.xjtu.toolbox.util.formatByteSize(size)
}

/** 学堂消息、公告每次取的条数（新站接口一页 20 条）；回来不足一页即到底。 */
const val LMS_MESSAGE_PAGE_SIZE = 20

/**
 * 测试（`/exams`）放进活动列表时用的 id：测试与活动不在一张表，编号会撞，
 * 取负后与活动 id 不相交，分栏、列表键、详情缓存照旧按整数 id 走。
 */
fun lmsExamActivityId(examId: Int): Int = -examId

@Serializable
data class LmsActivity(
    val id: Int = 0,
    val courseId: Int = 0,
    val type: LmsActivityType = LmsActivityType.UNKNOWN,
    /** 学校给的原始类型串（`lesson`、`tencent_meeting`…）：[type] 认不出的新类型靠它分栏、显示，不丢。 */
    val typeValue: String = "",
    val title: String = "",
    val moduleId: Int? = null,
    val startTime: String? = null,
    /** 可见起始（UTC）。与 [startTime]「能开始作答」不是一回事：实测两条作业里各只有一个字段有值 */
    val visibleStartAt: String? = null,
    val endTime: String? = null,
    val published: Boolean = false,
    val createdAt: String = "",
    val updatedAt: String = "",
    val submitByGroup: Boolean = false,
    val uploads: List<LmsUpload> = emptyList(),

    // 正文与作业字段
    /** 正文：作业/课件是作业说明（`data.description`），页面型是页面正文（`data.content`） */
    val description: String? = null,
    val groupId: Int? = null,
    val groupSetName: String? = null,
    val userSubmitCount: Int = 0,
    /** 只有详情接口给，列表里没有，不落盘（分数字段是 Any?，也序列化不了）。 */
    @Transient val submissionList: LmsSubmissionListResponse? = null,
    val averageScore: Double? = null,
    val highestScore: Double? = null,
    val lowestScore: Double? = null,
    val hasScoreCount: Int? = null,
    /**
     * 截止时间（UTC）。上游 `deadline`，与 [endTime] 多数一致但**以此为准**：实测 65 份作业里
     * 3 份不同，方向都是 endTime 更早（最多差 20 天）。
     *
     * 注意：**只有列表接口返回该字段**（详情 79 个键里没有），所以详情页显示的是调用方
     * 从列表合并进来的值（见 [LmsApi.mergeBrief]），合并不到时才退回 [endTime]。
     */
    val deadline: String? = null,
    /** 允许提交次数；[nonSubmitTimes] 为 true 表示不限次 */
    val submitTimes: Int? = null,
    val nonSubmitTimes: Boolean = false,
    /** 活动是否已结束。学堂关掉后 /blob 会 403，与列表里的 allow_download 无关。 */
    val isClosed: Boolean = false,

    // lesson 专有
    val replayCode: String? = null,
    val replayVideos: List<LmsReplayVideo> = emptyList(),
    val replayDownloadUrls: List<String> = emptyList(),
    val replayVideoCount: Int = 0,
    val lessonStart: String? = null,
    val lessonEnd: String? = null,

    // forum 专有
    val topicCategoryId: Int? = null,
    val topicCount: Int = 0,

    // lecture_live 专有
    val liveRoomName: String? = null,
    val liveRoomCode: String? = null,
    val liveStatus: String? = null,
    val liveInstructorNames: List<String> = emptyList(),
    val liveStreams: List<LmsLiveStream> = emptyList(),
    val liveReplayVideos: List<LmsReplayVideo> = emptyList(),
    val externalLiveId: Int? = null,
    val viewLive: Boolean = false,
    val viewRecord: Boolean = false,

    /** 仅活动详情读取，题组时间点不落盘。 */
    @Transient val interactionMaterial: LmsInteractionMaterial? = null,
)

sealed class LmsDownloadResult {
    data object Ok : LmsDownloadResult()
    /** 系统已完成文件写入，但下载管理没有登记成功。 */
    data object SavedWithoutRecord : LmsDownloadResult()
    data object Forbidden : LmsDownloadResult()
    data object Failed : LmsDownloadResult()
}

// ════════════════════════════════════════
//  课程公告 (Bulletin)
// ════════════════════════════════════════

@Serializable
data class LmsBulletinAuthor(
    val id: Int = 0,
    val name: String = "",
)

@Serializable
data class LmsBulletin(
    val id: Int = 0,
    val courseId: Int = 0,
    val title: String = "",
    val content: String = "",
    val createdAt: String = "",
    val updatedAt: String? = null,
    val createdBy: LmsBulletinAuthor = LmsBulletinAuthor(),
    val updatedBy: LmsBulletinAuthor? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val targets: List<String> = emptyList(),
    val targetsName: List<String> = emptyList(),
    val uploads: List<LmsUpload> = emptyList(),
    /** 全校公告才有；分类服务不可用时仍能展示正文。 */
    val classificationId: Int? = null,
    val classificationName: String? = null,
)

// ════════════════════════════════════════
//  作业提交
// ════════════════════════════════════════

data class LmsSubmissionCorrect(
    val id: Int = 0,
    val comment: String = "",
    val instructorScore: Any? = null,
    val score: Any? = null,
    val updatedAt: String = "",
    val uploads: List<LmsUpload> = emptyList()
)

data class LmsSubmissionItem(
    val id: Int = 0,
    val activityId: Int = 0,
    val studentId: Int = 0,
    val groupId: Int = 0,
    val canRetract: Boolean = false,
    /**
     * 草稿。上游 is_draft=true 表示只是暂存、**并未正式提交**。
     * 不区分的话学生会以为已经交了——这是本页最容易误导人的一个字段。
     */
    val isDraft: Boolean = false,
    val comment: String = "",
    val createdAt: String? = null,
    val createdBy: LmsSubmissionCreator = LmsSubmissionCreator(),
    val instructorComment: String = "",
    val isLatestVersion: Boolean = false,
    val isResubmitted: Boolean = false,
    val isRedo: Boolean = false,
    val mode: String = "",
    val status: String = "",
    val score: Any? = null,
    /** 最终成绩。多次提交按 score_rule 折算后的结果，score 为空时优先看它 */
    val finalScore: String? = null,
    val scoreAt: String? = null,
    val submittedAt: String? = null,
    val submitByInstructor: Boolean = false,
    val submissionCorrect: LmsSubmissionCorrect = LmsSubmissionCorrect(),
    val updatedAt: String? = null,
    val content: String = "",
    val uploads: List<LmsUpload> = emptyList()
) {
    /** 分数显示。score 为空时回退 final_score——多次提交的场次只有后者有值 */
    val scoreDisplay: String
        get() {
            val raw = when (score) {
                null -> finalScore
                is Number -> score.toString()
                else -> score.toString().ifEmpty { finalScore }
            }
            return raw?.takeIf { it.isNotBlank() && it != "null" } ?: "未评分"
        }

    /** 状态中文。草稿优先——它比 status 字段更能说明"到底交了没" */
    val statusLabel: String
        get() = if (isDraft) "草稿（未提交）" else when (status) {
            "submitted" -> "已提交"
            "graded" -> "已批改"
            "not_submitted" -> "未提交"
            "returned" -> "已退回"
            else -> status.ifEmpty { "未知" }
        }
}

data class LmsSubmissionCreator(
    val id: Int = 0,
    val name: String = "",
    val userNo: String = ""
)

data class LmsSubmissionListResponse(
    val list: List<LmsSubmissionItem> = emptyList(),
    val uploads: List<LmsUpload> = emptyList()
)

// ════════════════════════════════════════
//  直播流
// ════════════════════════════════════════

/** HLS 直播流（多机位） */
@Serializable
data class LmsLiveStream(
    val label: String = "",
    val src: String = "",
    val mute: Boolean = false,
    val type: String = "application/x-mpegURL"
) {
    /** 用户友好的标签 */
    val readableLabel: String
        get() = when {
            label.contains("instructor", ignoreCase = true) -> "教师画面"
            label.contains("encoder", ignoreCase = true) || label.contains("screen", ignoreCase = true) -> "电脑屏幕"
            label.isNotEmpty() -> label
            else -> "视频流"
        }

    val isInstructor: Boolean get() = label.contains("instructor", ignoreCase = true)
    val isEncoder: Boolean get() = label.contains("encoder", ignoreCase = true) || label.contains("screen", ignoreCase = true)
}

// ════════════════════════════════════════
//  回放视频
// ════════════════════════════════════════

/**
 * 学堂的视频地址（课堂回放、直播回放的 rms 预览地址）要带学堂的 Origin / Referer 才放行，
 * 不带就回 403。播放器一直带着；下载器也得带，不然同一个地址能播却下不了（#907）。
 * 只给校内域名加，外站地址原样请求。
 */
fun lmsVideoRequestHeaders(url: String, siteUrl: String = LMS_SITE_URL): Map<String, String> {
    val host = url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore(':').lowercase()
    if (host != "xjtu.edu.cn" && !host.endsWith(".xjtu.edu.cn")) return emptyMap()
    return mapOf("Origin" to siteUrl, "Referer" to "$siteUrl/")
}

/** 思源学堂站点（与登录用的 `LmsLogin.BASE_URL` 同一个）。 */
const val LMS_SITE_HOST = "lms-new.xjtu.edu.cn"
const val LMS_SITE_URL = "https://$LMS_SITE_HOST"

@Serializable
data class LmsReplayVideo(
    val id: Int = 0,
    val label: String = "",
    val mute: Boolean = false,
    val isBestAudio: Boolean = false,
    val playType: String = "",
    val downloadUrl: String = "",
    /** 在线播放地址，与 downloadUrl 是两个不同用途的字段（上游协议：download_url 用于下载，play_url 用于在线播放）。 */
    val playUrl: String = "",
    val fileKey: String = "",
    /** 字节数；Long：两三个小时的回放会超过 2GB。 */
    val size: Long = 0
) {

    /** 单文件下载地址。HLS 播放列表不能由文件下载队列处理。 */
    val fileDownloadUrl: String?
        get() = downloadUrl.trim().takeIf { it.isNotEmpty() && !it.contains(".m3u8", ignoreCase = true) }

    /** 人类可读的标签 */
    val readableLabel: String
        get() = when {
            label.contains("教师", ignoreCase = true) || label.contains("instructor", ignoreCase = true) -> "教师画面"
            label.contains("屏幕", ignoreCase = true) || label.contains("screen", ignoreCase = true) || label.contains("encoder", ignoreCase = true) -> "电脑屏幕"
            label.contains("best", ignoreCase = true) || isBestAudio -> "最佳音源"
            label.isNotEmpty() -> label
            else -> "视频 $id"
        }

    /** 文件大小；没给大小时为空串。 */
    val readableSize: String
        get() = if (size <= 0) "" else com.xjtu.toolbox.util.formatByteSize(size)
}

// ════════════════════════════════════════
//  讨论区 (Forum)
// ════════════════════════════════════════

@Serializable
data class LmsForumUser(
    val id: Int = 0,
    val name: String = "",
    val nickname: String? = null,
    val userNo: String? = null,
    val role: String? = null,
) {
    val roleLabel: String?
        get() = when (role?.lowercase()) {
            "teacher" -> "教师"
            "student" -> "学生"
            "ta", "assistant" -> "助教"
            else -> role?.takeIf { it.isNotBlank() }
        }
}

@Serializable
data class LmsForumTopic(
    val id: Int = 0,
    val categoryId: Int = 0,
    val title: String = "",
    val content: String = "",
    val createdAt: String = "",
    val updatedAt: String? = null,
    val createdBy: LmsForumUser = LmsForumUser(),
    val replyCount: Int = 0,
    val unreadReplyCount: Int = 0,
    val likeCount: Int = 0,
    val currentUserLiked: Boolean = false,
    val currentUserRead: Boolean = false,
    val isHotTopic: Boolean = false,
    val isTeacherTop: Boolean = false,
    val topicToppedSort: Int = 0,
    val userVisitsNumber: Int = 0,
    val uploads: List<LmsUpload> = emptyList(),
) {
    /** 是否置顶 */
    val isTopped: Boolean get() = isTeacherTop || topicToppedSort > 0
}

@Serializable
data class LmsForumReply(
    val id: Int = 0,
    val topicId: Int = 0,
    val content: String = "",
    val createdAt: String = "",
    val updatedAt: String? = null,
    val createdBy: LmsForumUser = LmsForumUser(),
    val likeCount: Int = 0,
    val currentUserLiked: Boolean = false,
    val replyCount: Int = 0,
    val userVisitsNumber: Int = 0,
    val comments: List<LmsForumComment> = emptyList(),
)

@Serializable
data class LmsForumComment(
    val id: Int = 0,
    val content: String = "",
    val createdAt: String = "",
    val createdBy: LmsForumUser = LmsForumUser(),
    val likeCount: Int = 0,
)

data class LmsForumCategoryResult(
    val page: Int = 1,
    val pageSize: Int = 10,
    val pages: Int = 1,
    val total: Int = 0,
    val topics: List<LmsForumTopic> = emptyList(),
)

/**
 * 课程里的一栏，对齐新站课程侧栏（课件、作业、测试、讨论区、问卷、直播）。
 * [key] 用字符串存：栏目以学校为准，新增的栏目也能原样存下、显示。
 */
@Serializable
data class LmsCategory(val key: String, val activityIds: List<Int>)

/**
 * 一门课的全部活动加分栏；作业交没交（[homeworkSubmitted]）随作业栏一起拿到，不必逐条问详情。
 * [homeworkComplete] = 作业确实查全了（活动列表和作业栏至少有一个拿到）：两个都没拿到时活动可能是空的，
 * 不能据此说这门课没有待交作业。
 */
@Serializable
data class LmsCourseOutline(
    val activities: List<LmsActivity> = emptyList(),
    val categories: List<LmsCategory> = emptyList(),
    val homeworkSubmitted: Map<Int, Boolean> = emptyMap(),
    val homeworkComplete: Boolean = true,
)

/** 新站的栏目名与显示顺序；[OTHER] 收学校分栏接口都没认领的活动。 */
object LmsCategoryKeys {
    const val COURSEWARE = "courseware"
    const val HOMEWORK = "homework"
    const val EXAM = "exam"
    const val FORUM = "forum"
    const val QUESTIONNAIRE = "questionnaire"
    const val LIVE = "liveVideo"
    const val OTHER = "other"
    val ORDER = listOf(COURSEWARE, HOMEWORK, EXAM, FORUM, QUESTIONNAIRE, LIVE, OTHER)
}

/**
 * 拿不到学校分栏接口时（serve 旧版、接口失败）的退路：按活动类型归栏，口径同新站前端的
 * `getCategoryAvailability`。有分栏接口时以接口为准，不走这里。
 */
fun lmsCategoriesByType(activities: List<LmsActivity>): List<LmsCategory> {
    val byKey = activities.groupBy { a ->
        when (a.type) {
            LmsActivityType.HOMEWORK -> LmsCategoryKeys.HOMEWORK
            LmsActivityType.EXAM -> LmsCategoryKeys.EXAM
            LmsActivityType.FORUM -> LmsCategoryKeys.FORUM
            LmsActivityType.QUESTIONNAIRE -> LmsCategoryKeys.QUESTIONNAIRE
            LmsActivityType.LECTURE_LIVE -> LmsCategoryKeys.LIVE
            LmsActivityType.LESSON, LmsActivityType.MATERIAL, LmsActivityType.ONLINE_VIDEO,
            LmsActivityType.PAGE, LmsActivityType.INTERACTION -> LmsCategoryKeys.COURSEWARE
            LmsActivityType.CLASSROOM, LmsActivityType.UNKNOWN -> LmsCategoryKeys.OTHER
        }
    }
    return LmsCategoryKeys.ORDER.mapNotNull { key -> byKey[key]?.let { LmsCategory(key, it.map(LmsActivity::id)) } }
}

/**
 * 学堂消息（新站 `/ntf/users/{uid}/notifications`）里的一条。字段按新站前端的跳转规则从 `payload` 里取：
 * 作业组取 `homework_id`、测试组取 `exam_id`、其余取 `activity_id`，都配 `course_id`；公告带 `bulletin_id`，
 * 有 `course_name` 的是课程公告，没有的是全校公告。
 */
@Serializable
data class LmsNotification(
    val id: String = "",
    val type: String = "",
    val unread: Boolean = false,
    /** 毫秒时间戳。 */
    val timestamp: Long = 0,
    val courseId: Int = 0,
    val courseName: String = "",
    /** 要跳去的活动；null = 只到课程（或是公告）。 */
    val activityId: Int? = null,
    val activityType: LmsActivityType = LmsActivityType.UNKNOWN,
    val bulletinId: Int? = null,
    /** 作业 / 测试 / 活动 / 公告的标题。 */
    val title: String = "",
    val deadline: String? = null,
    val score: String? = null,
)

/**
 * 学堂消息的一组，照新站消息页的分组（`activityNotificationTypes`）：通知按组发、按组各占一个系统通知渠道。
 * 消息接口要客户端点名类型，所以这份清单只能跟着新站前端走；学校新增的类型落进 [LmsNotificationGroups.OTHER]。
 */
data class LmsNotificationGroup(val key: String, val title: String, val types: List<String>)

object LmsNotificationGroups {
    val BULLETIN = LmsNotificationGroup("bulletin", "公告", listOf("bulletin_created", "bulletin_updated"))
    val ALERT = LmsNotificationGroup(
        "alert", "签到与学习提醒",
        listOf("rollcall_alert", "learning_activity_alert", "course_completeness_alert", "course_attendance_rate_alert"),
    )
    val HOMEWORK = LmsNotificationGroup(
        "homework", "作业",
        listOf(
            "homework_expiring", "homework_review_started", "course_homework_review_remind", "homework_redo",
            "course_homework_make_up", "course_homework_remind", "homework_score_updated", "homework_opened_for_submission",
            "homework_submitted", "inter_score_ended", "intra_score_ended",
        ),
    )
    val EXAM = LmsNotificationGroup(
        "exam", "测试",
        listOf("exam_submit_started", "exam_score_updated", "exam_expiring", "exam_make_up", "exam_submission_info"),
    )
    val FORUM = LmsNotificationGroup(
        "forum", "讨论",
        listOf("discussion_create", "topic_replies", "topic_secondary_replies", "topic_like", "discussion_score_updated"),
    )
    val LIVE = LmsNotificationGroup("live", "直播与录播", listOf("video_clipped", "video_generated", "book_live_will_begin"))
    val OTHER = LmsNotificationGroup(
        "other", "其他",
        listOf("activity_opened", "activity_expiring", "course_deleted", "questionnaire_remind"),
    )
    val ALL = listOf(BULLETIN, ALERT, HOMEWORK, EXAM, FORUM, LIVE, OTHER)

    /** 消息类型属于哪一组；认不出的归「其他」。 */
    fun of(type: String): LmsNotificationGroup = ALL.firstOrNull { type in it.types } ?: OTHER
}
