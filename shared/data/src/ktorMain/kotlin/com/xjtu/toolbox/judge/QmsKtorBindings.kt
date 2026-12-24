package com.xjtu.toolbox.judge

import com.xjtu.toolbox.account.KtorAccounts

actual abstract class QmsSite internal constructor() {
    internal abstract suspend fun send(query: QmsRequest): Pair<Int, String>
}

internal fun QmsSite(send: suspend (QmsRequest) -> Pair<Int, String>): QmsSite =
    object : QmsSite() {
        override suspend fun send(query: QmsRequest): Pair<Int, String> = send(query)
    }

internal actual suspend fun QmsSite.requestQms(query: QmsRequest) = send(query)

internal fun KtorAccounts.judge(epoch: Long, interactive: Boolean) =
    QmsJudgeSource(QmsSite { query ->
        withAccount(epoch) { it.qms(query, interactive) }
    })
