package com.xjtu.toolbox.officialservices

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 一轮刷新所属的账号：账号代数、激活账号、站点会话所在的账号命名空间。
 * 切号中三者可能暂时对不上，此时不发起请求。
 */
data class OfficialServicesAccountSnapshot(val epoch: Long, val accountId: String?, val sessionSuffix: String?) {
    val settled: Boolean
        get() = accountId == null || sessionSuffix == null || sessionSuffix == AccountContext.suffixFor(accountId)
}

interface OfficialServicesSource {
    val offlineIndex: OfficialServiceIndex? get() = null
    fun accountSnapshot(): OfficialServicesAccountSnapshot
    fun readCache(accountId: String?): String? = null
    fun writeCache(accountId: String?, raw: String) = Unit
    suspend fun fetchRaw(accountEpoch: Long): String

    /** 与本端推进账号代数的操作互斥；核对账号后才能提交缓存或界面。 */
    fun <T> withAccountLock(block: () -> T): T
    fun isAccountSwitch(error: Throwable): Boolean = false
    fun isAuthExpired(error: Throwable): Boolean = error is SessionExpiredFailure
}

/** 先出缓存再刷新，由本端提供原始响应与按账号绑定的缓存。 */
open class OfficialServicesDirectoryViewModel(
    private val source: OfficialServicesSource,
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private data class Directory(val owner: OfficialServicesAccountSnapshot, val groups: List<OfficialServiceGroup>)
    private var directory by mutableStateOf<Directory?>(null)
    internal val session get() = source.accountSnapshot()

    /** 身份变化后，即使旧页面还没离开，也不能沿用上一轮缓存、链接或收藏操作。 */
    val categories: List<OfficialServiceGroup>?
        get() = directory?.takeIf { it.owner == session }?.groups
    var refreshing by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var toast by mutableStateOf<String?>(null)

    internal val offlineIndex get() = source.offlineIndex

    // A delayed network choice or SSO result belongs to the exact list from which the tap came.
    internal fun canUse(list: List<OfficialServiceGroup>?, entry: OfficialServiceEntry): Boolean =
        list != null && list === categories &&
            list.any { group -> group.services.any { it == entry || entry in it.children } }

    internal fun canOpen(list: List<OfficialServiceGroup>?, entry: OfficialServiceEntry): Boolean =
        !entry.isZone && !entry.needsRefresh && canUse(list, entry)

    /** 刷新后的目录里同一个入口（使用次数这类会变的不算）；已经没有了是 null。 */
    internal fun current(entry: OfficialServiceEntry): OfficialServiceEntry? {
        val entries = categories.orEmpty().flatMap { group -> group.services.flatMap { listOf(it) + it.children } }
        return entries.firstOrNull { it == entry } ?: entries.firstOrNull {
            it.name == entry.name && it.url == entry.url && it.campusOnly == entry.campusOnly &&
                (it.url.isNotEmpty() || it.id == entry.id)
        }
    }

    internal fun updateFavorite(
        list: List<OfficialServiceGroup>?, entry: OfficialServiceEntry, toggle: (OfficialServiceEntry) -> Boolean,
    ): Boolean = source.withAccountLock { canUse(list, entry) && toggle(entry) }

    private val expired = Channel<Unit>(Channel.CONFLATED)
    val authExpired = expired.receiveAsFlow()
    private var job: Job? = null
    private var refreshId = 0L
    private var publishedId = 0L

    /** An explicit tap can follow only the matching result of this one refresh. */
    internal class OpenRequest(
        val preview: OfficialServiceEntry, val refreshId: Long, val owner: OfficialServicesAccountSnapshot,
    )

    internal fun refreshForOpen(list: List<OfficialServiceGroup>?, preview: OfficialServiceEntry): OpenRequest? {
        if (offlineIndex == null || !preview.needsRefresh || !canUse(list, preview)) return null
        val owner = session
        refresh()
        return OpenRequest(preview, refreshId, owner)
    }

    internal fun matchesRefresh(request: OpenRequest?, preview: OfficialServiceEntry): Boolean =
        request != null && request.owner == session && request.preview === preview &&
            request.refreshId == refreshId && request.refreshId == publishedId


    init {
        viewModelScope.launch {
            val start = source.accountSnapshot()
            val cached = withContext(workerDispatcher) {
                val index = offlineIndex
                if (index != null) {
                    if (start.settled && start.accountId != null) index.read(start) else null
                } else source.readCache(start.accountId)?.let { raw ->
                    runCatching { OfficialServicesQuery.parse(raw) }.getOrNull()
                }
            }
            if (!cached.isNullOrEmpty()) {
                source.withAccountLock {
                    if (source.accountSnapshot() == start) directory = Directory(start, cached)
                }
            }
            refresh()
        }
    }

    /**
     * 有数据时下拉刷新失败只提示一句，页面照旧；没数据时整页报错。
     *
     * 这一轮属于发起时的账号（[OfficialServicesAccountSnapshot]）：开头就绑定，切号进行中不发起；中途切号则结果作废——
     * 不写缓存、不上屏。最后的核对与写缓存放在推进账号代数的同一把锁里，二者不会交错。
     */
    fun refresh() {
        if (job?.isActive == true) return
        val requestId = ++refreshId
        job = viewModelScope.launch {
            refreshing = categories != null
            error = null
            val start = source.accountSnapshot()
            if (!start.settled) {
                // 切号进行到一半：这轮不拉，切完后页面随账号重建
                refreshing = false
                return@launch
            }
            // 成功、失败、被取消都要复位刷新态（取消会重新抛出，走不到末尾）
            try {
                runCatching {
                    withContext(workerDispatcher) {
                        val raw = source.fetchRaw(start.epoch)
                        val parsed = OfficialServicesQuery.parse(raw)
                        val preview = if (parsed.isNotEmpty()) bestEffortIndex { offlineIndex?.prepare(start, parsed) } else null
                        source.withAccountLock {
                            if (source.accountSnapshot() != start) return@withAccountLock null
                            if (offlineIndex == null && parsed.isNotEmpty()) source.writeCache(start.accountId, raw)
                            if (parsed.isNotEmpty()) bestEffortIndex { offlineIndex?.publish(preview) }
                            parsed
                        }
                    }
                }.onSuccess { parsed ->
                    if (parsed == null) return@onSuccess
                    // 核对与上屏同样和推进账号代数互斥：核对通过后不会有切号插进来再让旧结果上屏
                    source.withAccountLock {
                        when {
                            source.accountSnapshot() != start -> Unit
                            parsed.isNotEmpty() -> {
                                publishedId = requestId
                                directory = Directory(start, parsed)
                            }
                            // 空清单不覆盖已有目录（也没写缓存）
                            categories != null -> toast = CampusStrings.current.officialEmptyRefreshToast
                            else -> error = CampusStrings.current.officialEmptyError
                        }
                    }
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    if (!source.isAccountSwitch(e) && source.accountSnapshot() == start) {
                        // 已有目录时重认证仍失败：只提示、留在页面可手动重试；没数据时才退出重登（同 6.3.0）
                        if (source.isAuthExpired(e) && categories == null) expired.trySend(Unit)
                        val message = e.message?.takeIf { it.isNotBlank() } ?: CampusStrings.current.officialLoadFailed
                        if (categories == null) error = message else toast = CampusStrings.current.officialRefreshFailed(message)
                    }
                }
            } finally {
                refreshing = false
            }
        }
    }
}

/** An unavailable private cache must not hide a valid live response. */
private inline fun <T> bestEffortIndex(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
