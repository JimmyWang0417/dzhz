package com.xjtu.toolbox.notice.l10n

import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxSwipeAction
import com.xjtu.toolbox.inbox.InboxSwipeKind
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.notification.SourceCategory
import com.xjtu.toolbox.ui.l10n.CommonStringsTable

internal fun SourceCategory.localizedName(strings: NoticeStringsTable): String = when (this) {
    SourceCategory.GENERAL -> strings.sourceCatGeneral
    SourceCategory.ENGINEERING -> strings.sourceCatEngineering
    SourceCategory.SCIENCE -> strings.sourceCatScience
    SourceCategory.HUMANITIES -> strings.sourceCatHumanities
}

internal fun NotificationSource.localizedName(strings: NoticeStringsTable): String = when (this) {
    NotificationSource.JWC -> strings.sourceJwc
    NotificationSource.GS -> strings.sourceGs
    NotificationSource.QXS -> strings.sourceQxs
    NotificationSource.CY -> strings.sourceCy
    NotificationSource.PEC -> strings.sourcePec
    NotificationSource.FTI -> strings.sourceFti
    NotificationSource.XSC -> strings.sourceXsc
    NotificationSource.OA -> strings.sourceOa
    NotificationSource.EIEUG -> strings.sourceEieug
    NotificationSource.ME -> strings.sourceMe
    NotificationSource.EE -> strings.sourceEe
    NotificationSource.EPE -> strings.sourceEpe
    NotificationSource.AERO -> strings.sourceAero
    NotificationSource.MSE -> strings.sourceMse
    NotificationSource.CLET -> strings.sourceClet
    NotificationSource.HSCE -> strings.sourceHsce
    NotificationSource.SE -> strings.sourceSe
    NotificationSource.MATH -> strings.sourceMath
    NotificationSource.PHY -> strings.sourcePhy
    NotificationSource.CHEM -> strings.sourceChem
    NotificationSource.SLST -> strings.sourceSlst
    NotificationSource.SOM -> strings.sourceSom
    NotificationSource.RWXY -> strings.sourceRwxy
    NotificationSource.SFS -> strings.sourceSfs
    NotificationSource.LAW -> strings.sourceLaw
    NotificationSource.SEF -> strings.sourceSef
    NotificationSource.SPPA -> strings.sourceSppa
    NotificationSource.MARX -> strings.sourceMarx
    NotificationSource.XMTXY -> strings.sourceXmtxy
}

internal fun localizedCategoryLabel(key: String, strings: NoticeStringsTable): String = when (key) {
    InboxCategories.SELF -> strings.catSelf
    InboxCategories.SCHOOL_TODO -> strings.catSchoolTodo
    InboxCategories.BOOKING -> strings.catBooking
    InboxCategories.LIBRARY -> strings.catLibrary
    InboxCategories.LMS -> strings.catLms
    InboxCategories.COUPON -> strings.catCoupon
    InboxCategories.JUDGE -> strings.catJudge
    InboxCategories.GRADE -> strings.catGrade
    InboxCategories.SCHEDULE -> strings.catSchedule
    InboxCategories.ATTENDANCE -> strings.catAttendance
    InboxCategories.NOTICE -> strings.catNotice
    InboxCategories.BULLETIN -> strings.catBulletin
    InboxCategories.COMMUNITY -> strings.catCommunity
    InboxCategories.CAMPUS_CARD -> strings.catCampusCard
    InboxCategories.PIDAI -> strings.catPidai
    else -> if (InboxCategories.isSchool(key)) InboxCategories.schoolLabel(key) else InboxCategories.label(key)
}

internal fun InboxSwipeAction.localizedLabel(strings: NoticeStringsTable, common: CommonStringsTable): String = when (this) {
    InboxSwipeAction.NONE -> strings.swipeActionNone
    InboxSwipeAction.COMPLETE -> strings.swipeActionComplete
    InboxSwipeAction.DELETE -> common.delete
    InboxSwipeAction.IGNORE -> strings.swipeActionIgnore
    InboxSwipeAction.CLEAR -> strings.swipeActionClear
    InboxSwipeAction.READ -> strings.swipeActionRead
}

internal fun InboxSwipeKind.localizedLabel(strings: NoticeStringsTable): String = when (this) {
    InboxSwipeKind.SELF -> strings.swipeKindSelf
    InboxSwipeKind.TODO -> strings.swipeKindTodo
    InboxSwipeKind.MESSAGE -> strings.swipeKindMessage
}

internal fun localizedImportanceLabel(level: Int, strings: NoticeStringsTable): String? = when (level) {
    InboxRules.IMPORTANCE_LOW -> strings.importanceLow
    InboxRules.IMPORTANCE_MEDIUM -> strings.importanceMedium
    InboxRules.IMPORTANCE_HIGH -> strings.importanceHigh
    else -> null
}

internal fun localizedOverdueText(overdueMs: Long, strings: NoticeStringsTable): String {
    val minutes = (overdueMs / 60_000).toInt()
    val hours = minutes / 60
    return when {
        minutes < 1 -> strings.overdueJustNow
        minutes < 60 -> strings.overdueMinutes(minutes)
        hours < 24 -> if (minutes % 60 == 0) strings.overdueHours(hours) else strings.overdueHoursMinutes(hours, minutes % 60)
        else -> strings.overdueDays(hours / 24)
    }
}

internal fun localizedTopicLabel(topic: String, strings: NoticeStringsTable): String = when (topic) {
    "奖学金" -> strings.topicScholarship // l10n-ignore
    "推免" -> strings.topicTuimian // l10n-ignore
    "竞赛" -> strings.topicCompetition // l10n-ignore
    "讲座" -> strings.topicLecture // l10n-ignore
    "考试" -> strings.topicExam // l10n-ignore
    "选课" -> strings.topicCourseSelection // l10n-ignore
    "实习" -> strings.topicInternship // l10n-ignore
    "评优" -> strings.topicAwards // l10n-ignore
    "志愿" -> strings.topicVolunteer // l10n-ignore
    else -> topic
}
