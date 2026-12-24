package com.xjtu.toolbox.util

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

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
            "网页会话清理超时，请稍后重试或更新系统 WebView。"
        }
    }
}

internal class WebViewStorageGuard(
    private val intent: SharedPreferences,
    private val barrier: WebViewClearBarrier,
    private val browserWaitMillis: Long = 1_500,
) {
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
            // Identity changes must complete even if persistence fails. Admission retains the failure.
            markerFailure = try {
                val editor = intent.edit().putBoolean("required", true)
                if (accountSwitchedInMemory) editor.putBoolean(KEY_ACCOUNT_SWITCHED, true)
                check(editor.commit()) { "无法保存网页会话清理状态" }
                null
            } catch (error: Exception) { error }
        }) {
            check(
                intent.edit()
                    .putBoolean("required", false)
                    .putBoolean(KEY_ACCOUNT_SWITCHED, false)
                    .commit(),
            ) { "无法确认网页会话清理状态" }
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
    suspend fun awaitReady(requireConfirmed: Boolean = true): Boolean {
        try {
            synchronized(this) {
                val failure = barrier.failure
                if (failure is WebViewCleanupUnsupportedException) return false
                if (!barrier.hasAttempt &&
                    (requireConfirmed || requiredInMemory || intent.getBoolean("required", false))) {
                    clear()
                } else if (!barrier.isClearing && (failure != null || markerFailure != null)) {
                    clear()
                }
            }
            if (requireConfirmed) barrier.awaitReady(retryFailure = false)
            else barrier.awaitReady(waitMillis = browserWaitMillis, retryFailure = false)
            markerFailure?.let { throw it }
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

    companion object {
        internal const val KEY_ACCOUNT_SWITCHED = "account_switched"

        internal fun defaultUnconfirmedWarning(requireConfirmed: Boolean): String =
            if (requireConfirmed) {
                "当前系统 WebView 无法确认本地存储已清空，如遇登录状态异常请重新进入。（点击关闭）"
            } else {
                "网页存储清理未确认，当前网页可能保留旧登录状态。（点击关闭）"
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
                        "当前 Android 系统 WebView 不支持确认存储清理完成，请更新系统 WebView 后重试。",
                    )
                }
                deleteBrowsingDataCompat(Runnable { complete(Result.success(Unit)) })
            } catch (error: Exception) { complete(Result.failure(error)) }
        }
    } catch (error: Exception) { complete(Result.failure(error)) }
}

/** Publish before identity changes. The callback-less framework deletion cannot release this barrier. */
internal object WebViewAccountStorage {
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
    fun unconfirmedWarning(
        context: Context,
        requireConfirmed: Boolean,
        hasMultipleAccounts: Boolean = false,
    ): String? = runCatching {
        guard(context).unconfirmedWarning(requireConfirmed, hasMultipleAccounts)
    }.getOrElse {
        WebViewStorageGuard.defaultUnconfirmedWarning(requireConfirmed)
    }
    suspend fun awaitReady(context: Context, requireConfirmed: Boolean = true): Boolean {
        try {
            val current = guard(context)
            if (initializationFailure != null) {
                current.clear()
                initializationFailure = null
            }
            return current.awaitReady(requireConfirmed)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (!requireConfirmed && !barrier.isClearing) return false
            throw error
        }
    }
}
