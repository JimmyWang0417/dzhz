package com.xjtu.toolbox.notification

import com.xjtu.toolbox.auth.readCard
import com.xjtu.toolbox.auth.readScores

import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.card.CampusCardApiCore
import com.xjtu.toolbox.jwapp.JwappApiCore

internal suspend fun CampusSession.reminderGrades() =
    JwappApiCore { url, json, _ -> readScores(url, json, interactive = false) }.getGrade()

internal suspend fun CampusSession.reminderBalance() = CampusCardApiCore {
    readCard(it, interactive = false)
}.let { api ->
    api.getCardInfo() to api.getTransactions(page = 1, pageSize = CampusWatch.BALANCE_SAMPLE_SIZE).second
}
