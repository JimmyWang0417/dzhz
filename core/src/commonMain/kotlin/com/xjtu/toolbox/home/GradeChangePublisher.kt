package com.xjtu.toolbox.home

import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.jwapp.NewGradeCursor
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.notification.GradeCursorStore

fun publishGradeChange(terms: List<TermScore>, account: String?, onNew: (Int) -> Unit = {}): Int {
    val total = terms.sumOf { it.scoreList.size }
    if (total == 0) return 0
    val fresh = GradeCursorStore.advance(terms, account)
    if (fresh.isNotEmpty()) {
        onNew(fresh.size)
        val names = fresh.map { NewGradeCursor.displayName(it.courseName) }
        InboxStore.post(OwnInbox.grade(fresh.size, total, names), account)
    }
    return fresh.size
}
