package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.bulletin.MarketUpdateChannel
import com.xjtu.toolbox.bulletin.MobileUpdates
import kotlinx.coroutines.withTimeoutOrNull

/** 发行渠道启用后交给本机应用市场核对当前包。未上架的构建不查询、不打开更新面板。 */
internal fun phoneUpdates(
    version: String, code: Int, marketEnabled: Boolean = false, current: () -> Boolean = { true },
): MobileUpdates {
    suspend fun market(op: String) = Host.call(op, "", enqueueWith = { enqueue ->
        mobileAccounts.withIdentityLock { if (current()) enqueue() }
    })
    val channel = if (marketEnabled) MarketUpdateChannel(
        id = "appgallery",
        checkCurrentApp = {
            withTimeoutOrNull(15_000L) { market("marketCheck") }
                ?: error("应用市场检查超时")
        },
        showUpdateDialog = { market("marketUpdate") == "ok" },
    ) else null
    return MobileUpdates(version, code, channel, current)
}
