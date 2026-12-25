package com.xjtu.toolbox.network

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.ProxySelector
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 进程共享的 OkHttp 基础客户端。各处用 `HttpClients.base.newBuilder()` 派生自己的配置，
 * 共用连接池和调度线程；cookie 由各自的 CookieJar 管，不会串。
 */
object HttpClients {
    private class CacheKey(
        val trustStore: String?,
        val proxySelector: ProxySelector?,
    ) {
        fun matches(trustStore: String?, proxySelector: ProxySelector?): Boolean =
            this.trustStore == trustStore && this.proxySelector === proxySelector
    }

    @Volatile
    private var cached: Pair<CacheKey, OkHttpClient>? = null

    /** 没自带 UA 的请求补上 [APP_UA]。OkHttp 跟随跳转时沿用原请求头，进统一认证的每一跳也是这一串。 */
    val base: OkHttpClient
        get() {
            val trustStore = System.getProperty("javax.net.ssl.trustStore")
            val proxySelector = ProxySelector.getDefault()
            cached?.let { (key, client) -> if (key.matches(trustStore, proxySelector)) return client }
            return synchronized(this) {
                cached?.let { (key, client) -> if (key.matches(trustStore, proxySelector)) return@synchronized client }
                OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        // 同步请求的应用拦截器跑在发起线程上，[cancellingCalls] 靠它认领请求
                        scopedCalls.get()?.register(chain.call())
                        val request = chain.request()
                        chain.proceed(
                            if (request.header("User-Agent") != null) request
                            else request.newBuilder().header("User-Agent", APP_UA).build(),
                        )
                    }
                    .build()
                    .also { cached = CacheKey(trustStore, proxySelector) to it }
            }
        }
}

/** 一个 [cancellingCalls] 作用域里登记的请求。 */
private class ScopedCalls {
    private val calls = ConcurrentHashMap.newKeySet<Call>()

    @Volatile
    private var cancelled = false

    /** 先登记再看标志，[cancelAll] 先立标志再遍历：两边交错时请求总有一边取消到。 */
    fun register(call: Call) {
        calls.add(call)
        if (cancelled) call.cancel()
    }

    fun cancelAll() {
        cancelled = true
        calls.forEach(Call::cancel)
    }
}

private val scopedCalls = ThreadLocal<ScopedCalls?>()

/**
 * [block] 里同步发出（`execute()`）的请求随协程取消而 `Call.cancel()`。阻塞读不响应协程取消，
 * 服务器慢慢吐数据时每次读都不超时，外层 `withTimeout` 到点也收不回线程；被打断的请求抛 IOException。
 */
suspend fun <T> cancellingCalls(block: suspend () -> T): T = coroutineScope {
    val calls = ScopedCalls()
    val finished = AtomicBoolean()
    // 发起线程可能正堵在读上，取消时监听要在别的线程醒来；UNDISPATCHED 让它在 block 开始前就挂好
    val watcher = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (!finished.get()) calls.cancelAll()
        }
    }
    try {
        withContext(scopedCalls.asContextElement(calls)) { block() }.also { finished.set(true) }
    } catch (e: IOException) {
        ensureActive()
        throw e
    } finally {
        watcher.cancel()
    }
}
