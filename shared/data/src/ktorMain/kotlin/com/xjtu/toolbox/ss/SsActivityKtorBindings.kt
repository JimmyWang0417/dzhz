package com.xjtu.toolbox.ss

import com.xjtu.toolbox.account.KtorAccounts

class SsActivitySite internal constructor(private val accounts: KtorAccounts, private val epoch: Long) {
    internal suspend fun activityCall(query: SsActivityRequest) =
        accounts.withAccount(epoch) { it.activityCall(query) }

    internal suspend fun activityCover(url: String, referer: String) =
        accounts.withAccount(epoch) { it.activityCover(url, referer) }
}
