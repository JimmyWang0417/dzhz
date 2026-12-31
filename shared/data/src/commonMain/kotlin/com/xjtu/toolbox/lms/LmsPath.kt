package com.xjtu.toolbox.lms

/** 同一套数字路径槽位同时用于构造业务请求与收紧网关白名单。 */
internal enum class LmsPath(private val template: String, val write: Boolean = false) {
    ACTIVITIES("api/courses/{id}/activities"),
    EXAMS("api/courses/{id}/exams"),
    COURSEWARES("api/course/{id}/coursewares"),
    HOMEWORKS("api/courses/{id}/homework-activities"),
    LIVE("api/courses/{id}/live-activities"),
    ROLLCALL_STATUS("api/course/{id}/rollcall/is-ongoing"),
    CURRENT_ROLLCALLS("api/course/{id}/student-onprogress-rollcalls"),
    ROLLCALL_DETAIL("api/rollcall/{id}"),
    ANSWER_NUMBER_ROLLCALL("api/rollcall/{id}/answer_number_rollcall", write = true),
    STUDENT_ROLLCALLS("api/course/{id}/student/{id}/rollcalls"),
    ONGOING_INTERACTIONS("api/courses/interaction/on-going"),
    CLASSROOM_QUIZZES("api/courses/{id}/classroom-list"),
    CLASSROOM_QUIZ_DETAIL("api/classroom-exams/{id}"),
    CLASSROOM_QUIZ_RESULT("api/classroom/{id}/result"),
    COURSE_INTERACTIONS("api/courses/{id}/interactions"),
    INTERACTION_SUBMISSION("api/interaction-activities/{id}/submission"),
    STUDENT_STATS("api/stat/students/{id}/courses/{id}"),
    MY_COMPLETENESS("api/course/{id}/my-completeness"),
    RECENT_COURSES("api/user/recently-visited-courses"),
    COURSEWARE_QUIZZES("api/courseware-quiz/activity/{id}/quizzes"),
    VIDEO_QUIZZES("api/courseware-quiz/online-video/{id}/quizzes"),
    QUIZ_SUBJECTS("api/courseware-quiz/quiz/{id}/subjects"),
    QUIZ_SUBMISSION("api/courseware-quiz/quiz/{id}/my-submission"),
    VIDEO_QUIZ_SUBMISSION("api/courseware-quiz/online-video/quiz/{id}/my-submission"),
    UNPLAYED_SEGMENTS("api/online-videos/{id}/unplayed-segments"),
    COURSE_AI_CAPABILITIES("api/air-credit/user/courses/ai-ability"),
    COURSE_ASSISTANT("api/air-agent/courses/{id}/persona"),
    COURSE_KNOWLEDGE_NODES("api/course/{id}/knowledge-nodes"),
    KNOWLEDGE_NODE("api/knowledge-node/{id}"),
    COURSE_CORRECTIONS("api/courses/{id}/correction-books"),
    CORRECTION_SUBJECT("api/correction-books/{id}/subject"),
    COURSE_NOTEBOOK("api/notebooks/{id}"),
    ACTIVITY("api/activities/{id}"),
    GROUP_SUBMISSIONS("api/activities/{id}/groups/{id}/submission_list"),
    STUDENT_SUBMISSIONS("api/activities/{id}/students/{id}/submission_list"),
    MARKED("api/submissions/{id}/marked_attachments"),
    PLAYER("api/lessons/{id}/player-url"),
    BLOB("api/uploads/{id}/blob"),
    PREVIEW("api/uploads/reference/document/{id}/url"),
    CATEGORY("api/forum/categories/{id}"),
    REPLIES("api/forum/topics/{id}/replies"),
    BULLETINS("api/courses/{id}/bulletins"),
    ORG_BULLETIN_DETAIL("api/org-bulletin/bulletins/{id}"),
    NOTIFICATIONS("ntf/users/{id}/notifications"),
    UNREAD("ntf/users/{id}/notifications/unread-count"),
    READ_NOTIFICATIONS("ntf/users/{id}/notifications/read", write = true),
    READ_ORG("api/org-bulletin/bulletins/{id}/read", write = true),
    READ_COURSE("api/bulletins/{id}/read", write = true);

    fun path(id: Int = 0, owner: Int? = null): String {
        val path = template.replaceFirst("{id}", id.toString())
        return if (owner == null) path else path.replaceFirst("{id}", owner.toString())
    }

    private val pattern by lazy { Regex("/" + template.split("{id}").joinToString("[0-9]+") { Regex.escape(it) }) }
    fun matches(encodedPath: String) = pattern.matches(encodedPath)

    companion object {
        const val ORG_BULLETINS = "api/org-bulletin/bulletins"
        const val COURSE_BULLETINS = "api/course-bulletins"
        const val ORG_BULLETIN_CLASSIFICATIONS = "api/org-bulletin/classifications"
        const val ORG_ID = "org_id"
        const val TYPES = "types"

        private val fixedReads = setOf(
            LmsLogin.COURSES_PATH, "/${LmsIndexProfile.PATH}", "/${LmsIndexProfile.PROFILE}",
            "/$ORG_BULLETINS", "/$COURSE_BULLETINS", "/$ORG_BULLETIN_CLASSIFICATIONS",
        )

        fun isReadPath(path: String) = path in fixedReads || entries.any { !it.write && it.matches(path) }
    }
}
