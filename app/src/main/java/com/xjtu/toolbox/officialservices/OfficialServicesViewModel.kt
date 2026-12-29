package com.xjtu.toolbox.officialservices

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.data.DataCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 「官方服务」的数据层，与 6.3.0「移动交大」同一套：先出缓存再刷新；
 * 拉清单走 [OfficialServicesApi.fetchRaw]（`executeWithReAuth`，令牌失效自动重登一网通办）。
 */
/**
 * 一轮刷新所属的账号：账号代数、激活账号、站点会话所在的账号命名空间。
 * 切号时代数先加、会话先换，激活账号最后才改——三者对不上就是「切号进行到一半」。
 */
internal data class AccountSnapshot(val epoch: Long, val accountId: String?, val sessionSuffix: String?) {
    /** 会话命名空间与激活账号一致（匿名或未知时不判）。 */
    val settled: Boolean
        get() = accountId == null || sessionSuffix == null || sessionSuffix == AccountContext.suffixFor(accountId)

    companion object {
        fun now(site: SiteSession) = AccountSnapshot(AccountContext.switchEpoch, AccountContext.activeAccountId, site.manager?.accountSuffix)
    }
}

internal class OfficialServicesViewModel(
    private val site: SiteSession,
    /** 按账号取缓存：DataCache 的目录在构造时绑定账号，传进来的就是这轮刷新所属的那个。 */
    private val cache: (accountId: String?) -> DataCache,
) : ViewModel() {
    private val api = OfficialServicesApi(site)

    /** null = 还没有任何数据（缓存也没有）。 */
    var categories by mutableStateOf<List<OfficialCategory>?>(null); private set
    var refreshing by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var toast by mutableStateOf<String?>(null)

    private val expired = Channel<Unit>(Channel.CONFLATED)
    val authExpired = expired.receiveAsFlow()
    private var job: Job? = null

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                cache(AccountContext.activeAccountId).getStale(OfficialServicesApi.CACHE_KEY)?.let { runCatching { OfficialServicesApi.parse(it) }.getOrNull() }
            }?.takeIf { it.isNotEmpty() }?.let { categories = it }
            refresh()
        }
    }

    /**
     * 有数据时下拉刷新失败只提示一句，页面照旧；没数据时整页报错。
     *
     * 这一轮属于发起时的账号（[AccountSnapshot]）：开头就绑定，切号进行中不发起；中途切号则结果作废——
     * 不写缓存、不上屏。最后的核对与写缓存放在推进账号代数的同一把锁里，二者不会交错。
     */
    fun refresh() {
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            refreshing = categories != null
            error = null
            val start = AccountSnapshot.now(site)
            if (!start.settled) {
                // 切号进行到一半：这轮不拉，切完后页面随账号重建
                refreshing = false
                return@launch
            }
            // 成功、失败、被取消都要复位刷新态（取消会重新抛出，走不到末尾）
            try {
                val store = cache(start.accountId)
                runCatching {
                    withContext(Dispatchers.IO) {
                        val raw = api.fetchRaw(start.epoch)
                        val parsed = OfficialServicesApi.parse(raw)
                        synchronized(AccountContext) {
                            if (AccountSnapshot.now(site) != start) throw AccountSwitchedException(AppStrings.current.officialTitle)
                            if (parsed.isNotEmpty()) store.put(OfficialServicesApi.CACHE_KEY, raw)
                        }
                        parsed
                    }
                }.onSuccess { parsed ->
                    // 核对与上屏同样和推进账号代数互斥：核对通过后不会有切号插进来再让旧结果上屏
                    synchronized(AccountContext) {
                        when {
                            AccountSnapshot.now(site) != start -> Unit
                            parsed.isNotEmpty() -> categories = parsed
                            // 空清单不覆盖已有目录（也没写缓存）
                            categories != null -> toast = AppStrings.current.officialRefreshEmpty
                            else -> error = AppStrings.current.officialEmptyRetry
                        }
                    }
                }.onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    if (e !is AccountSwitchedException && AccountSnapshot.now(site) == start) {
                        // 已有目录时重认证仍失败：只提示、留在页面可手动重试；没数据时才退出重登（同 6.3.0）
                        if (e is AuthExpiredException && categories == null) expired.trySend(Unit)
                        val message = e.message?.takeIf { it.isNotBlank() } ?: AppStrings.current.officialLoadFailed
                        if (categories == null) error = message else toast = AppStrings.current.officialRefreshFailed(message)
                    }
                }
            } finally {
                refreshing = false
            }
        }
    }
}
