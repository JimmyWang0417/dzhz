package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.data.DataCache
import kotlinx.coroutines.Dispatchers

internal typealias AccountSnapshot = OfficialServicesAccountSnapshot

internal class OfficialServicesViewModel(
    site: SiteSession,
    cache: (accountId: String?) -> DataCache,
) : OfficialServicesDirectoryViewModel(AndroidOfficialServicesSource(site, cache), Dispatchers.IO)

private class AndroidOfficialServicesSource(
    private val site: SiteSession,
    private val cache: (accountId: String?) -> DataCache,
) : OfficialServicesSource {
    private val api = OfficialServicesApi(site)

    override fun accountSnapshot() =
        AccountSnapshot(AccountContext.switchEpoch, AccountContext.activeAccountId, site.manager?.accountSuffix)

    override fun readCache(accountId: String?): String? = cache(accountId).getStale(OfficialServicesApi.CACHE_KEY)

    override fun writeCache(accountId: String?, raw: String) {
        cache(accountId).put(OfficialServicesApi.CACHE_KEY, raw)
    }

    override suspend fun fetchRaw(accountEpoch: Long): String = api.fetchRaw(accountEpoch)

    override fun <T> withAccountLock(block: () -> T): T = synchronized(AccountContext, block)

    override fun isAccountSwitch(error: Throwable): Boolean = error is AccountSwitchedException

    override fun isAuthExpired(error: Throwable): Boolean = error is AuthExpiredException
}
