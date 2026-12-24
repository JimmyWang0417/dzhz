package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.BrowserSessionHandoff
import com.xjtu.toolbox.account.BrowserLoginScope
import com.xjtu.toolbox.account.browserCookieInstalls
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.campusIcon
import com.xjtu.toolbox.browser.browserCarriesCampusSession
import com.xjtu.toolbox.browser.browserHost
import com.xjtu.toolbox.officialservices.OfficialServicesAccountSnapshot
import com.xjtu.toolbox.officialservices.OfficialServicesSource
import com.xjtu.toolbox.platform.BitmapLruCache
import com.xjtu.toolbox.platform.decodeImage
import com.xjtu.toolbox.platform.decodeImageSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Each committed account owns a separate memory cache. Catalog links never go to ordinary storage. */
internal class KtorDirectory(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val owner: String?,
    cache: com.xjtu.toolbox.schedule.ScheduleCacheStore,
) : OfficialServicesSource {
    override val offlineIndex = com.xjtu.toolbox.officialservices.OfficialServiceIndex(cache) {
        com.xjtu.toolbox.auth.casSha256(it.encodeToByteArray()).toHexString()
    }
    val icons = BitmapLruCache(4L * 1024 * 1024)

    fun cachedIcon(url: String) = withAccountLock { if (current(owner)) icons[url] else null }

    suspend fun icon(url: String) = try {
        cachedIcon(url) ?: withContext(Dispatchers.Default) {
            if (!current(owner)) return@withContext null
            val data = campusPublicClient.campusIcon(url) ?: return@withContext null
            val size = decodeImageSize(data) ?: return@withContext null
            if (size.width.toLong() * size.height > 4096L * 4096L) return@withContext null
            decodeImage(data, size, 256)
        }?.let { bitmap ->
            currentCoroutineContext().ensureActive()
            withAccountLock {
                bitmap.takeIf { current(owner) }?.also { icons[url] = it }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null // The shared component keeps its original letter fallback.
    }

    override fun accountSnapshot() = OfficialServicesAccountSnapshot(
        AccountContext.switchEpoch, AccountContext.activeAccountId, AccountContext.suffixFor(owner),
    )

    private fun current(id: String?) = owner != null && owner == id && accounts.ownsSession(epoch, owner)

    // Refresh only the current app session. Browser cookies still require a separate tap.
    suspend fun warmUpSso() {
        if (!current(owner)) return
        accounts.withAccount(epoch) { it.prepareBrowserSso() }
    }

    fun browserSession(url: String, scope: BrowserLoginScope = BrowserLoginScope.TARGET_ONLY): BrowserSessionHandoff {
        val host = browserHost(url).ifEmpty { null }
        if (!url.startsWith("https://") || !browserCarriesCampusSession(host, destinationHost = null, url = url)) {
            return BrowserSessionHandoff(url, { false }) { emptyList() }
        }
        return BrowserSessionHandoff(url, { current(owner) }) {
            accounts.withAccount(epoch) { it.browserCookieInstalls(url, scope) }
        }
    }

    fun openInBrowser(url: String, pageVisible: () -> Boolean, open: (String) -> Unit) {
        withAccountLock {
            if (current(owner) && pageVisible()) open(url)
        }
    }

    suspend fun offCampus(mode: String): Boolean? {
        fun checkOwner() {
            if (!current(owner)) throw CancellationException("账号已切换")
        }
        checkOwner()
        val verdict = try {
            accounts.withAccount(epoch) { it.directoryOffCampus(mode, ::defaultNetworkOnline) }
        } catch (_: AccountSwitchedException) {
            throw CancellationException("账号已切换")
        }
        checkOwner()
        return verdict
    }

    override suspend fun fetchRaw(accountEpoch: Long): String {
        if (accountEpoch != epoch || !current(owner)) throw AccountSwitchedException("")
        return accounts.withAccount(epoch) { it.officialServices() }
    }

    override fun <T> withAccountLock(block: () -> T) = accounts.withIdentityLock(block)
    override fun isAccountSwitch(error: Throwable) = error is AccountSwitchedException
}
