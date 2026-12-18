package com.xjtu.toolbox.telemetry

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal interface TelemetryTransport {
    suspend fun postEvents(json: String): Boolean
    suspend fun postForget(json: String): Boolean
}

/** 只走 HTTPS JSON POST，短超时，不带 cookie、账号或任何第三方请求头。 */
internal class OkHttpTelemetryTransport(baseUrl: String) : TelemetryTransport {
    private val base = baseUrl.trim().trimEnd('/')
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    override suspend fun postEvents(json: String): Boolean = post("$base/v1/events", json)

    override suspend fun postForget(json: String): Boolean = post("$base/v1/forget", json)

    private suspend fun post(url: String, json: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "dzhz-android-telemetry/1")
                .post(json.toRequestBody(jsonType))
                .build()
            client.newCall(request).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }
}

/**
 * 遥测状态机。所有状态转换和网络请求都在同一把互斥锁之后，避免开关、前后台与重试互相穿插。
 * 网络失败一律只保留队列并返回 false，不向业务抛出异常。
 */
internal class TelemetryEngine(
    private val store: TelemetryStore,
    private val transport: TelemetryTransport,
    private val version: TelemetryVersionInfo,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()

    suspend fun onForeground(): Boolean = mutex.withLock {
        var flushed = true
        if (store.isEnabled()) {
            runCatching { store.enqueueDailyActive(now()) }
            flushed = flushLocked()
        }
        val forgotten = retryForgetsLocked()
        flushed && forgotten
    }

    suspend fun setEnabled(enabled: Boolean): Boolean = mutex.withLock {
        if (enabled) {
            runCatching {
                store.enable()
                store.enqueueDailyActive(now())
            }
            val flushed = flushLocked()
            val forgotten = retryForgetsLocked()
            flushed && forgotten
        } else {
            val disabled = runCatching { store.disable() }.isSuccess
            if (!disabled) return@withLock false
            retryForgetsLocked()
        }
    }

    private suspend fun flushLocked(): Boolean {
        val installId = store.installId() ?: return !store.isEnabled()
        val events = store.pendingEvents()
        if (events.isEmpty()) return true
        val batch = TelemetryBatch(
            schemaVersion = 1,
            platform = TELEMETRY_PLATFORM_ANDROID,
            installId = installId,
            versionName = version.versionName,
            versionCode = version.versionCode,
            channel = version.channel,
            events = events,
        )
        val accepted = runCatching { transport.postEvents(telemetryJson.encodeToString(batch)) }
            .getOrDefault(false)
        return accepted && runCatching { store.removeEvents(events.map { it.id }.toSet()) }.getOrDefault(false)
    }

    private suspend fun retryForgetsLocked(): Boolean {
        var allDone = true
        for (id in store.pendingForgets()) {
            val accepted = runCatching {
                transport.postForget(telemetryJson.encodeToString(TelemetryForgetRequest(id)))
            }.getOrDefault(false)
            if (accepted) {
                val cleared = runCatching { store.clearPendingForget(id) }.getOrDefault(false)
                if (!cleared) allDone = false
            } else {
                allDone = false
            }
        }
        return allDone
    }
}
