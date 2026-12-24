package com.xjtu.toolbox.ss

import com.xjtu.toolbox.account.KtorAccounts

actual abstract class SsActivitySite internal constructor() {
    internal abstract suspend fun activityCallImpl(query: SsActivityRequest): Pair<Int, String>
    internal abstract suspend fun activityCoverImpl(url: String, referer: String): ByteArray?
}

internal fun SsActivitySite(
    accounts: KtorAccounts,
    epoch: Long,
    interactive: Boolean = true,
): SsActivitySite = object : SsActivitySite() {
    override suspend fun activityCallImpl(query: SsActivityRequest) =
        accounts.withAccount(epoch) { it.activityCall(query, interactive) }

    override suspend fun activityCoverImpl(url: String, referer: String) =
        accounts.withAccount(epoch) { it.activityCover(url, referer) }
}

internal actual suspend fun SsActivitySite.activityCall(query: SsActivityRequest): Pair<Int, String> =
    activityCallImpl(query)

internal actual suspend fun SsActivitySite.activityCover(url: String, referer: String): ByteArray? =
    activityCoverImpl(url, referer)
