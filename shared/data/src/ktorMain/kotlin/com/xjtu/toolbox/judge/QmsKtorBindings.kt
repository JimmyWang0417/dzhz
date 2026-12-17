package com.xjtu.toolbox.judge

import com.xjtu.toolbox.account.KtorAccounts

class QmsSite internal constructor(
    internal val send: suspend (QmsRequest) -> Pair<Int, String>,
)

internal suspend fun QmsSite.requestQms(query: QmsRequest) = send(query)

internal fun KtorAccounts.judge(epoch: Long, interactive: Boolean) =
    QmsJudgeSource(QmsSite { query ->
        withAccount(epoch) { it.qms(query, interactive) }
    })
