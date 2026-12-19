package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.campusIcon
import com.xjtu.toolbox.platform.BitmapLruCache
import com.xjtu.toolbox.platform.decodeImage
import com.xjtu.toolbox.platform.decodeImageSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.officialservices.OfficialServicesAccountSnapshot
import com.xjtu.toolbox.officialservices.OfficialServicesSource

/** Each committed account owns a separate memory cache. Catalog links never go to ordinary storage. */
internal class KtorDirectory(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val owner: String?,
) : OfficialServicesSource {
    private var cached: String? = null
    val icons = BitmapLruCache(4L * 1024 * 1024)

    suspend fun icon(url: String) = try {
        withContext(Dispatchers.Default) {
            if (!current(owner)) return@withContext null
            val data = campusPublicClient.campusIcon(url) ?: return@withContext null
            val size = decodeImageSize(data) ?: return@withContext null
            if (size.width.toLong() * size.height > 4096L * 4096L) return@withContext null
            decodeImage(data, size, 256)
        }?.takeIf { current(owner) }?.also { icons[url] = it }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null // The shared component keeps its original letter fallback.
    }

    override fun accountSnapshot() = OfficialServicesAccountSnapshot(
        AccountContext.switchEpoch, AccountContext.activeAccountId, AccountContext.suffixFor(owner),
    )

    private fun current(id: String?) = owner != null && owner == id &&
        AccountContext.switchEpoch == epoch && AccountContext.activeAccountId == owner

    override fun readCache(accountId: String?) = withAccountLock { cached.takeIf { current(accountId) } }
    override fun writeCache(accountId: String?, raw: String) {
        if (current(accountId)) cached = raw
    }

    suspend fun offCampus(mode: String): Boolean? {
        fun checkOwner() {
            if (owner == null || !accounts.ownsSession(epoch, owner)) throw CancellationException("账号已切换")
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
