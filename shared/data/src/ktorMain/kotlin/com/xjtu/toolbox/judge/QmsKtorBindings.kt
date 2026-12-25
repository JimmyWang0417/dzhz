package com.xjtu.toolbox.judge

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.qms

/** Ktor 端的学生评教站点会话封装。 */
actual abstract class QmsSite internal constructor(
    internal val send: suspend (QmsRequest) -> Pair<Int, String>,
)

internal actual suspend fun QmsSite.requestQms(query: QmsRequest): Pair<Int, String> = send(query)

/** 基于当前 [CampusSession] 创建学生评教数据源。 */
internal fun CampusSession.judge(interactive: Boolean = true): QmsJudgeSource =
    QmsJudgeSource(object : QmsSite({ query -> qms(query, interactive) }) {})

/** 基于 [KtorAccounts] 与会话代次创建学生评教数据源。 */
internal fun KtorAccounts.judge(epoch: Long, interactive: Boolean = true): QmsJudgeSource =
    QmsJudgeSource(object : QmsSite({ query -> withAccount(epoch) { it.qms(query, interactive) } }) {})
