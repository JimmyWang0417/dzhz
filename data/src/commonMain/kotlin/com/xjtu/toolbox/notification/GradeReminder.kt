package com.xjtu.toolbox.notification

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.jwapp.NewGradeCursor
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.nav.AppRoute

/** 宿主确认请求仍属于当前账号后调用。首页和后台以同一个成绩游标决定哪一方发提醒。 */
class GradeReminder(private val state: ReminderState = ReminderState()) {
    fun check(
        terms: List<TermScore>,
        account: String?,
        expectedGeneration: Int? = null,
        onFresh: (Int) -> Unit = {},
    ): ReminderMessage? {
        return state.recordGradeCheck(expectedGeneration) { publish(terms, account, onFresh = onFresh) }
    }

    /** Android 在取数前已检查开关，并在送达失败时把未提醒的门数交给小岱。 */
    internal fun publish(
        terms: List<TermScore>,
        account: String?,
        onFresh: (Int) -> Unit = {},
        deliver: ((ReminderMessage) -> Boolean)? = null,
    ): ReminderMessage? {
        val total = terms.sumOf { it.scoreList.size }
        if (total == 0) return null
        val fresh = GradeCursorStore.advance(terms, account)
        if (fresh.isEmpty()) return null
        // 锁屏和收纳只展示课名、门数，不包含分数。
        val names = fresh.map { NewGradeCursor.displayName(it.courseName) }
        InboxStore.post(OwnInbox.grade(fresh.size, total, names), account)
        val message = ReminderMessage(ReminderMessage.GRADE, DataStrings.current.gradeReminderNewGrade, NewGradeCursor.summary(fresh), AppRoute.JwappScore)
        onFresh(fresh.size)
        if (deliver?.invoke(message) == false) GradeCursorStore.addPending(fresh.size, account)
        return message
    }
}
