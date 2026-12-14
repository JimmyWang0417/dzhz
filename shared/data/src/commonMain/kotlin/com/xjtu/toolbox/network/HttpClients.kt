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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * App 发往学校的唯一 UA，写死，不随系统 WebView 或 OkHttp 版本变化。
 *
 * 统一认证的登录态（TGC）绑定提交密码时的 UA，换 UA 访问就被当成没登录；两种 UA 轮流提交密码会互相
 * 挤掉登录态。所以 OkHttp 和内置浏览器都用这一串。改它会让每个用户重新提交一次密码（可能还要短信验证）。
 * 扫码登录另加 [SUPERAPP_UA_SUFFIX]。
 */
const val APP_UA =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

/** 统一认证的扫码接口只认 UA 以它结尾的客户端（学校官方 App 的标识）；扫码接口不校验 TGC 绑定的 UA。 */
const val SUPERAPP_UA_SUFFIX = " SuperApp"

/**
 * 进程共享的 OkHttp 基础客户端。各处用 `HttpClients.base.newBuilder()` 派生自己的配置，
 * 共用连接池和调度线程；cookie 由各自的 CookieJar 管，不会串。
 */
object HttpClients {
    /** 没自带 UA 的请求补上 [APP_UA]。OkHttp 跟随跳转时沿用原请求头，进统一认证的每一跳也是这一串。 */
    val base: OkHttpClient by lazy {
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
