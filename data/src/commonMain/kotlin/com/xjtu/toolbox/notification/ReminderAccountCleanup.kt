package com.xjtu.toolbox.notification

import com.xjtu.toolbox.termreport.TermReportGrades
import com.xjtu.toolbox.termreport.YearReportReminder

/** 先清快照，再删除账号及其缓存，期间阻止后台考试检查向该账号的收纳补写消息。 */
suspend fun <T> withExamReminderCacheCleared(account: String, remove: suspend () -> T): T =
    ExamChangeTracker().withCacheCleared(account) {
        ReminderState().apply {
            clearExamAndBalance(account)
            clearLmsAccount(account)
        }
        GradeCursorStore.clearAccount(account)
        // 键里带着学号和 GitHub 用户名，不删会留在本机
        CommunityWatch().clearAccount(account)
        TermReportGrades.clearAccount(account)
        YearReportReminder.clearAccount(account)
        remove()
    }
