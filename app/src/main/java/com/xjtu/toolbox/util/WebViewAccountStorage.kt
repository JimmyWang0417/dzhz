package com.xjtu.toolbox.util

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import com.xjtu.toolbox.account.AccountContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import com.xjtu.toolbox.app.l10n.AppStrings

internal class WebViewCleanupUnsupportedException(message: String) : IllegalStateException(message)

/** Each attempt waits for the previous clear and publishes completion only after all storage callbacks. */
internal class WebViewClearBarrier(
    private val timeoutMillis: Long = 15_000,
    private val start: ((Result<Unit>) -> Unit) -> Unit,
) {
    @Volatile private var pending: CompletableDeferred<Unit>? = null
    @Volatile private var currentFailure: Throwable? = null
    private var latestIntent: () -> Unit = {}
    private var latestSuccess: () -> Unit = {}
    val isClearing: Boolean get() = pending?.isCompleted == false
    val hasAttempt: Boolean get() = pending != null
    val failure: Throwable? get() = currentFailure

    @Synchronized fun clear(beforePublish: () -> Unit = {}, onLatestSuccess: () -> Unit = {}) {
        // Persist and publish under the same lock as completion, so an older callback cannot erase new intent.
        beforePublish()
        latestIntent = beforePublish
        latestSuccess = onLatestSuccess
        currentFailure = null
        val previous = pending
        val completion = CompletableDeferred<Unit>()
        pending = completion
        fun begin() {
            try {
                start { result ->
                    synchronized(this) {
                        try {
                            result.getOrThrow()
                            if (pending === completion) onLatestSuccess()
                            completion.complete(Unit)
                        } catch (error: Exception) {
                            if (pending === completion) currentFailure = error
                            completion.completeExceptionally(error)
                        }
                    }
                }
            } catch (error: Exception) {
                if (pending === completion) currentFailure = error
                completion.completeExceptionally(error)
            }
        }
        if (previous == null) begin() else previous.invokeOnCompletion { begin() }
    }

    suspend fun awaitReady(waitMillis: Long = timeoutMillis, retryFailure: Boolean = true) {
        // A new entry/retry gets a new attempt; never release the barrier by ignoring a failure.
        synchronized(this) { if (retryFailure && pending?.isCancelled == true) clear(latestIntent, latestSuccess) }
        // One caller keeps one budget even if identity changes queue more deletion callbacks.
        check(withTimeoutOrNull(waitMillis) {
            var current = pending
            while (current != null) {
                try {
                    current.await()
                } catch (error: WebViewCleanupUnsupportedException) {
                    val latest = pending
                    if (current === latest) throw error
                    current = latest
                    continue
                }
                val latest = pending
                if (current === latest) break
                current = latest
            }
            true
        } == true) {
            AppStrings.current.utilWebviewClearTimeout
        }
    }
}

internal class WebViewStorageGuard(
    private val intent: SharedPreferences,
    private val barrier: WebViewClearBarrier,
    private val browserWaitMillis: Long = 1_500,
    /** 此刻网页该用谁的身份；null = 说不清，一律按「上个进程留下的数据不可信」处理。 */
    private val currentOwner: () -> String? = { null },
) {
    /** 本进程里认领了网页数据的身份；写盘失败时只剩这一份，下次启动会重新清理。 */
    @Volatile private var ownerInMemory: String? = null
    @Volatile private var markerFailure: Exception? = null
    @Volatile private var requiredInMemory = false
    @Volatile private var confirmedInProcess = false
    @Volatile private var accountSwitchedInMemory = false
    @Volatile private var cleanupGeneration = 0
    @Volatile private var warnedUnsupportedGeneration = -1

    @Synchronized fun markAccountTransition() {
        accountSwitchedInMemory = true
        runCatching { intent.edit().putBoolean(KEY_ACCOUNT_SWITCHED, true).commit() }
    }

    @Synchronized fun clear() {
        cleanupGeneration++
        barrier.clear(beforePublish = {
            requiredInMemory = true
            confirmedInProcess = false
            val lastOwner = ownerInMemory
            ownerInMemory = null
            // Identity changes must complete even if persistence fails. Admission retains the failure.
            markerFailure = try {
                // 归属和「待清理」一起落盘：换身份后旧归属不再作数
                val previous = lastOwner ?: intent.getString(KEY_OWNER, null)
                if (previous != null && previous != currentOwner()) accountSwitchedInMemory = true
                val editor = intent.edit().putBoolean("required", true).remove(KEY_OWNER)
                if (accountSwitchedInMemory) editor.putBoolean(KEY_ACCOUNT_SWITCHED, true)
                check(editor.commit()) { AppStrings.current.utilWebviewClearStateSaveFailed }
                null
            } catch (error: Exception) { error }
        }) {
            check(
                intent.edit()
                    .putBoolean("required", false)
                    .putBoolean(KEY_ACCOUNT_SWITCHED, false)
                    .commit(),
            ) { AppStrings.current.utilWebviewClearStateUnconfirmed }
            markerFailure = null
            requiredInMemory = false
            accountSwitchedInMemory = false
            confirmedInProcess = true
        }
    }

    /**
     * 对不支持 DELETE_BROWSING_DATA 的旧版 WebView 降噪：
     * - 单账号且从未切换/退出/删号时，已执行 removeAllCookies + deleteAllData，不再弹横幅；
     * - 发生过跨账号流转或存在多账号时，同一进程同一清理轮次仅提示一次。
     */
    @Synchronized fun unconfirmedWarning(
        requireConfirmed: Boolean,
        hasMultipleAccounts: Boolean = false,
    ): String? {
        val warningText = defaultUnconfirmedWarning(requireConfirmed)
        if (barrier.failure !is WebViewCleanupUnsupportedException) return warningText
        val switched = accountSwitchedInMemory ||
            runCatching { intent.getBoolean(KEY_ACCOUNT_SWITCHED, false) }.getOrDefault(true)
        if (!switched && !hasMultipleAccounts) return null
        if (warnedUnsupportedGeneration == cleanupGeneration) return null
        warnedUnsupportedGeneration = cleanupGeneration
        return warningText
    }

    /**
     * 普通浏览限时等待，但任何排队中的清理未结束前不允许加载。
     * 若系统 WebView 不支持带回调的 DELETE_BROWSING_DATA（已执行 removeAllCookies 与旧版 deleteAllData），
     * 降级放行并返回 false，避免旧版系统 WebView 无法打开所有校内网页。
     */
    suspend fun awaitReady(requireConfirmed: Boolean = true, retryUnsupported: Boolean = false): Boolean {
        try {
            synchronized(this) {
                val failure = barrier.failure
                if (failure is WebViewCleanupUnsupportedException && !retryUnsupported) return false
                val unfinished = requiredInMemory || intent.getBoolean("required", false)
                val settled = !unfinished && !barrier.isClearing && failure == null && markerFailure == null
                val owned = settled && ownedByCurrent()
                if (!barrier.hasAttempt && unfinished) {
                    clear()
                } else if (requireConfirmed && settled && !owned) {
                    clear()
                } else if (!barrier.isClearing && (failure != null || markerFailure != null)) {
                    clear()
                }
            }
            if (requireConfirmed) barrier.awaitReady(retryFailure = false)
            else barrier.awaitReady(waitMillis = browserWaitMillis, retryFailure = false)
            markerFailure?.let { throw it }
            if (requireConfirmed) claim()
            return confirmedInProcess
        } catch (error: CancellationException) {
            throw error
        } catch (error: WebViewCleanupUnsupportedException) {
            return false
        } catch (error: Exception) {
            if (!requireConfirmed && !barrier.isClearing) return false
            throw error
        }
    }

    /**
     * 现有的网页数据是不是当前身份自己的。是就接着用（缓存、网页登录都留着），不用每次冷启动都清一遍；
     * 归属对不上、没记过、或上次没清完，都不算，照旧先清。
     */
    private fun ownedByCurrent(): Boolean {
        val owner = currentOwner()
        // 认不出身份时沿用老规矩：本进程确认清理过一次就够
        if (owner == null) return confirmedInProcess
        val recorded = ownerInMemory ?: if (barrier.hasAttempt) null else intent.getString(KEY_OWNER, null)
        // 本进程刚清完、还没人认领：里面是空的，直接用
        if (recorded == null) return confirmedInProcess
        if (recorded != owner) return false
        confirmedInProcess = true
        return true
    }

    /** 只认 Cookie 清理完毕、旧接口也已执行但缺完成回调的情况。不能用横幅有无代替判断。 */
    @Synchronized fun legacyCleanupFor(owner: String): Boolean =
        owner.isNotBlank() && currentOwner() == owner &&
            !barrier.isClearing && barrier.failure is WebViewCleanupUnsupportedException &&
            markerFailure == null && !accountSwitchedInMemory && !intent.getBoolean(KEY_ACCOUNT_SWITCHED, false)

    /** 放行认证入口之前记下「从现在起网页数据归谁」。写不进去只影响下次启动多清一遍。 */
    @Synchronized private fun claim() {
        val owner = currentOwner() ?: return
        if (!confirmedInProcess || ownerInMemory == owner) return
        ownerInMemory = owner
        runCatching { intent.edit().putString(KEY_OWNER, owner).commit() }
    }

    companion object {
        internal const val KEY_ACCOUNT_SWITCHED = "account_switched"
        internal const val KEY_OWNER = "owner"

        internal fun defaultUnconfirmedWarning(requireConfirmed: Boolean): String =
            if (requireConfirmed) {
                AppStrings.current.utilWebviewStorageUnconfirmedBanner
            } else {
                AppStrings.current.utilWebviewStorageUnconfirmedGeneric
            }
    }
}

internal fun clearWebViewBrowsingData(
    removeAllCookies: ((Boolean) -> Unit) -> Unit = { CookieManager.getInstance().removeAllCookies(it) },
    flushCookies: () -> Unit = { CookieManager.getInstance().flush() },
    supportsDeleteBrowsingData: () -> Boolean = {
        WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)
    },
    deleteBrowsingDataCompat: (Runnable) -> Unit = {
        WebStorageCompat.deleteBrowsingData(WebStorage.getInstance(), it)
    },
    deleteAllDataLegacy: () -> Unit = { WebStorage.getInstance().deleteAllData() },
    complete: (Result<Unit>) -> Unit,
) {
    try {
        removeAllCookies {
            try {
                flushCookies()
                if (!supportsDeleteBrowsingData()) {
                    // 旧版系统 WebView 不支持带完成回调的 DELETE_BROWSING_DATA，仍调用旧接口尽力清理。
                    deleteAllDataLegacy()
                    throw WebViewCleanupUnsupportedException(
                        AppStrings.current.utilWebviewUnsupportedClear,
                    )
                }
                deleteBrowsingDataCompat(Runnable { complete(Result.success(Unit)) })
            } catch (error: Exception) { complete(Result.failure(error)) }
        }
    } catch (error: Exception) { complete(Result.failure(error)) }
}

/** Publish before identity changes. The callback-less framework deletion cannot release this barrier. */
internal object WebViewAccountStorage {
    private const val GUEST_OWNER = "guest"
    private var guard: WebViewStorageGuard? = null
    @Volatile private var initializationFailure: Exception? = null
    private val barrier = WebViewClearBarrier { complete ->
        Handler(Looper.getMainLooper()).post {
            clearWebViewBrowsingData(complete = complete)
        }
    }
    val isClearing: Boolean get() = barrier.isClearing
    @Synchronized private fun guard(context: Context): WebViewStorageGuard =
        guard ?: WebViewStorageGuard(
            context.applicationContext.getSharedPreferences("webview_cleanup", Context.MODE_PRIVATE), barrier,
            currentOwner = { AccountContext.activeAccountId ?: GUEST_OWNER },
        ).also { guard = it }
    fun markAccountTransition(context: Context) {
        runCatching { guard(context).markAccountTransition() }
    }
    fun clear(context: Context) {
        try {
            guard(context).clear()
            initializationFailure = null
        } catch (error: Exception) {
            initializationFailure = error
        }
    }
    fun legacyCleanupFor(context: Context, owner: String): Boolean =
        initializationFailure == null && guard(context).legacyCleanupFor(owner)

    fun unconfirmedWarning(
        context: Context,
        requireConfirmed: Boolean,
        hasMultipleAccounts: Boolean = false,
    ): String? = runCatching {
        guard(context).unconfirmedWarning(requireConfirmed, hasMultipleAccounts)
    }.getOrElse {
        WebViewStorageGuard.defaultUnconfirmedWarning(requireConfirmed)
    }
    suspend fun awaitReady(
        context: Context,
        requireConfirmed: Boolean = true,
        retryUnsupported: Boolean = false,
    ): Boolean {
        try {
            val current = guard(context)
            if (initializationFailure != null) {
                current.clear()
                initializationFailure = null
            }
            return current.awaitReady(requireConfirmed, retryUnsupported)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (!requireConfirmed && !barrier.isClearing) return false
            throw error
        }
    }
}
