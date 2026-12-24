package com.xjtu.toolbox.ss

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.CasClient
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.CasResponse
import com.xjtu.toolbox.auth.activityCall
import com.xjtu.toolbox.auth.activityCover

actual abstract class SsActivitySite internal constructor(
    internal val accounts: KtorAccounts,
    internal val epoch: Long,
    internal val interactive: Boolean = true,
)

internal class KtorSsActivitySite(
    accounts: KtorAccounts,
    epoch: Long,
    interactive: Boolean = true,
) : SsActivitySite(accounts, epoch, interactive)

internal actual suspend fun SsActivitySite.activityCall(query: SsActivityRequest): Pair<Int, String> =
    accounts.withAccount(epoch) { it.activityCall(query, interactive) }

internal actual suspend fun SsActivitySite.activityCover(url: String, referer: String): ByteArray? =
    accounts.withAccount(epoch) { it.activityCover(url, referer) }

actual abstract class SsProfileSite internal constructor(
    internal val client: CasClient,
)

internal class KtorSsProfileSite(client: CasClient) : SsProfileSite(client)

internal actual suspend fun SsProfileSite.profileCall(request: CasRequest): CasResponse =
    client.exchange(request, followRedirects = true)
