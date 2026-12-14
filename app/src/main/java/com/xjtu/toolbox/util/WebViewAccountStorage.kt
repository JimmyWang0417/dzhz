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
                current.await()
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

    @Synchronized fun clear() {
        barrier.clear(beforePublish = {
            requiredInMemory = true
            confirmedInProcess = false
            // Identity changes must complete even if persistence fails. Admission retains the failure.
            markerFailure = try {
                check(intent.edit().putBoolean("required", true).commit()) { "无法保存网页会话清理状态" }
                null
            } catch (error: Exception) { error }
        }) {
            check(intent.edit().putBoolean("required", false).commit()) { "无法确认网页会话清理状态" }
            markerFailure = null
            requiredInMemory = false
            confirmedInProcess = true
        }
    }

    /**
     * Ordinary browsing has a bounded wait, but cannot load while any queued deletion is still running.
     * A completed failure may use compatibility admission; strict entries keep requiring confirmed cleanup.
     * Strict entries always clear on first process use, including after a marker failed to reach disk.
     * Ordinary entries also retain their warning until this process confirms cleanup.
     */
    suspend fun awaitReady(requireConfirmed: Boolean = true): Boolean {
        try {
            synchronized(this) {
                val failure = barrier.failure
                if (failure is WebViewCleanupUnsupportedException) throw failure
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
        } catch (error: Exception) {
            if (!requireConfirmed && !barrier.isClearing) return false
            throw error
        }
    }
}

/** Publish before identity changes. The callback-less framework deletion cannot release this barrier. */
internal object WebViewAccountStorage {
    private var guard: WebViewStorageGuard? = null
    @Volatile private var initializationFailure: Exception? = null
    private val barrier = WebViewClearBarrier { complete ->
        Handler(Looper.getMainLooper()).post {
            try {
                CookieManager.getInstance().removeAllCookies {
                    try {
                        CookieManager.getInstance().flush()
                        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
                            throw WebViewCleanupUnsupportedException(
                                "当前 Android 系统 WebView 不支持确认存储清理完成，请更新系统 WebView 后重试。",
                            )
                        }
                        WebStorageCompat.deleteBrowsingData(WebStorage.getInstance()) { complete(Result.success(Unit)) }
                    } catch (error: Exception) { complete(Result.failure(error)) }
                }
            } catch (error: Exception) { complete(Result.failure(error)) }
        }
    }
    val isClearing: Boolean get() = barrier.isClearing
    @Synchronized private fun guard(context: Context): WebViewStorageGuard =
        guard ?: WebViewStorageGuard(
            context.applicationContext.getSharedPreferences("webview_cleanup", Context.MODE_PRIVATE), barrier,
        ).also { guard = it }
    fun clear(context: Context) {
        try {
            guard(context).clear()
            initializationFailure = null
        } catch (error: Exception) {
            initializationFailure = error
        }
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
