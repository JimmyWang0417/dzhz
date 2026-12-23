package com.xjtu.toolbox.telemetry

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TelemetryTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val idA = "a".repeat(32)
    private val idB = "b".repeat(32)
    private val dayOne = Instant.parse("2026-12-19T03:00:00Z").toEpochMilli()
    // UTC 16:00 已经是北京时间次日 00:00。
    private val dayTwo = Instant.parse("2026-12-19T16:00:00Z").toEpochMilli()

    private fun freshPrefs(): SharedPreferences =
        app.getSharedPreferences("telemetry_test_${UUID.randomUUID()}", Context.MODE_PRIVATE)

    @Test
    fun defaultIsOptOutAndCreatesNothingUntilExplicitlyEnabled() {
        val prefs = freshPrefs()
        var generated = 0
        val store = TelemetryStore(prefs, newId = { generated += 1; idA }, now = { dayOne })

        assertNull(store.consent())
        assertFalse(store.isEnabled())
        assertNull(store.installId())
        assertFalse(store.enqueueDailyActive())
        assertTrue(store.pendingEvents().isEmpty())
        assertEquals(0, generated)

        store.enable()
        assertTrue(store.isEnabled())
        assertEquals(idA, store.installId())
        assertEquals(1, generated)

        // 再次打开不是重新安装：不能换 ID，也不能丢队列。
        assertTrue(store.enqueueDailyActive(eventId = "1".repeat(32)))
        store.enable()
        assertEquals(idA, store.installId())
        assertEquals(1, store.pendingEvents().size)
    }

    @Test
    fun dailyActiveIsIdempotentPerBeijingDayAndRollsOverAtMidnight() {
        val prefs = freshPrefs()
        val store = TelemetryStore(prefs, newId = { idA }, now = { dayOne })
        store.enable()

        // eventId 由生产随机数生成；直接断言格式和事件内容，避免依赖固定实现。
        assertTrue(store.enqueueDailyActive(occurredAtMs = dayOne))
        assertFalse(store.enqueueDailyActive(occurredAtMs = dayOne + 60_000))
        assertEquals(1, store.pendingEvents().size)
        val first = store.pendingEvents().single()
        assertEquals("app_active", first.name)
        assertEquals("2026-12-19T03:00:00Z", first.occurredAt)
        assertTrue(first.id.matches(Regex("^[0-9a-f]{32}$")))
        assertTrue(store.enqueueDailyActive(occurredAtMs = dayTwo))
        assertEquals(2, store.pendingEvents().size)
        assertEquals("2026-12-19T16:00:00Z", store.pendingEvents().last().occurredAt)

        assertEquals("2026-12-19", beijingTelemetryDay(dayTwo - 1000))
        assertEquals("2026-12-20", beijingTelemetryDay(dayTwo))
    }

    @Test
    fun randomInstallIdIsDedicated128BitHex() {
        val ids = List(100) { randomTelemetryId() }
        assertTrue(ids.all { it.matches(Regex("^[0-9a-f]{32}$")) })
        assertEquals(100, ids.toSet().size)
    }

    @Test
    fun buildChannelsKeepLocalDebugOutAndTagDevPreviewPackagesSeparately() {
        val url = "https://api.dzhz.top/telemetry"
        assertFalse(telemetryAvailableFor(debug = true, preview = false, baseUrl = url))
        assertFalse(telemetryAvailableFor(debug = false, preview = false, baseUrl = ""))
        assertTrue(telemetryAvailableFor(debug = false, preview = false, baseUrl = url))
        assertTrue(telemetryAvailableFor(debug = false, preview = true, baseUrl = url))
        assertTrue(telemetryAvailableFor(debug = true, preview = true, baseUrl = url))

        assertEquals("release", telemetryChannelFor(debug = false, preview = false, devApp = false))
        assertEquals("beta", telemetryChannelFor(debug = false, preview = true, devApp = false))
        assertEquals("dev", telemetryChannelFor(debug = true, preview = true, devApp = true))
        assertEquals("dev", telemetryChannelFor(debug = true, preview = true, devApp = false))
    }

    @Test
    fun successfulBatchIsRemovedAndSameDayForegroundDoesNotRepeatIt() = runBlocking {
        val prefs = freshPrefs()
        var nowMs = dayOne
        val store = TelemetryStore(prefs, newId = { idA }, now = { nowMs })
        val transport = FakeTransport()
        val engine = TelemetryEngine(store, transport, TelemetryVersionInfo("6.6.8", 111, "release"), now = { nowMs })

        // 尚未同意：前台、后台都不产生请求或队列。
        assertTrue(engine.onForeground())
        assertTrue(transport.events.isEmpty())
        assertNull(store.installId())

        assertTrue(engine.setEnabled(true))
        assertEquals(1, transport.events.size)
        val batch = Json { ignoreUnknownKeys = true }.decodeFromString<TelemetryBatch>(transport.events.single())
        assertEquals(1, batch.schemaVersion)
        assertEquals("android", batch.platform)
        assertEquals(idA, batch.installId)
        assertEquals("6.6.8", batch.versionName)
        assertEquals(111, batch.versionCode)
        assertEquals("release", batch.channel)
        assertEquals("2026-12-19T03:00:00Z", batch.events.single().occurredAt)
        assertEquals("app_active", batch.events.single().name)
        assertTrue(store.pendingEvents().isEmpty())

        // 同一天再次回前台只尝试发送队列，不重复产生事件。
        nowMs = dayOne + 3_600_000
        assertTrue(engine.onForeground())
        assertEquals(1, transport.events.size)
    }

    @Test
    fun failedUploadKeepsQueueAndNextDayAddsSecondEventUntilRetrySucceeds() = runBlocking {
        val prefs = freshPrefs()
        var nowMs = dayOne
        val store = TelemetryStore(prefs, newId = { idA }, now = { nowMs })
        val transport = FakeTransport()
        val engine = TelemetryEngine(store, transport, TelemetryVersionInfo("6.6.8-beta.3", 111, "beta"), now = { nowMs })
        assertTrue(engine.setEnabled(true))
        assertEquals("6.6.8-beta.3", transport.lastBatch().versionName)
        assertEquals("beta", transport.lastBatch().channel)

        nowMs = dayTwo
        transport.eventsOk = false
        assertFalse(engine.onForeground())
        assertEquals(1, store.pendingEvents().size)
        assertEquals(2, transport.events.size)

        // 网络恢复后同一天再次前台：重发的是已排队事件，不会多排一条。
        transport.eventsOk = true
        nowMs = dayTwo + 60_000
        assertTrue(engine.onForeground())
        assertEquals(3, transport.events.size)
        val retried = transport.lastBatch()
        assertEquals(1, retried.events.size)
        assertEquals(Instant.ofEpochMilli(dayTwo).toString(), retried.events.single().occurredAt)
        assertTrue(store.pendingEvents().isEmpty())
    }

    @Test
    fun decliningCreatesIdentifierQueuesOnlyOptOutAndKeepsItAcrossRestart() = runBlocking {
        val prefs = freshPrefs()
        var generated = 0
        val store = TelemetryStore(prefs, newId = { generated += 1; idA }, now = { dayOne })
        val transport = FakeTransport()
        val engine = TelemetryEngine(store, transport, TelemetryVersionInfo("6.6.8", 111, "release"), now = { dayOne })

        // 暂不开启也生成独立随机 ID，但只上报 opt_out，不产生 app_active，也不调用彻底删除。
        assertTrue(engine.setEnabled(false))
        assertEquals(1, generated)
        assertEquals(TelemetryConsent.DISABLED, store.consent())
        assertEquals(idA, store.installId())
        assertTrue(store.pendingEvents().isEmpty())
        val optedOut = transport.lastBatch()
        assertEquals(idA, optedOut.installId)
        assertEquals("6.6.8", optedOut.versionName)
        assertEquals(111, optedOut.versionCode)
        assertEquals("release", optedOut.channel)
        assertEquals("opt_out", optedOut.events.single().name)
        assertEquals("2026-12-19T03:00:00Z", optedOut.events.single().occurredAt)
        assertTrue(optedOut.events.single().props.isEmpty())
        assertTrue(transport.forgets.isEmpty())
        assertTrue(store.pendingForgets().isEmpty())

        // 模拟重启后仍保持暂不开启和同一 ID，不重复上报状态，更不会变回活跃统计。
        val reopened = TelemetryStore(prefs, newId = { idB }, now = { dayTwo })
        val reopenedTransport = FakeTransport()
        val reopenedEngine = TelemetryEngine(
            reopened, reopenedTransport, TelemetryVersionInfo("6.6.8", 111, "release"), now = { dayTwo },
        )
        assertTrue(reopenedEngine.onForeground())
        assertEquals(TelemetryConsent.DISABLED, reopened.consent())
        assertEquals(idA, reopened.installId())
        assertTrue(reopenedTransport.events.isEmpty())
        assertTrue(reopenedTransport.forgets.isEmpty())
        assertTrue(reopenedEngine.setEnabled(false))
        assertTrue(reopenedTransport.events.isEmpty())
    }

    @Test
    fun failedOptOutIsRetriedWhileDeclinedWithoutCreatingActiveData() = runBlocking {
        val prefs = freshPrefs()
        var nowMs = dayOne
        val store = TelemetryStore(prefs, newId = { idA }, now = { nowMs })
        val transport = FakeTransport()
        val engine = TelemetryEngine(store, transport, TelemetryVersionInfo("6.6.8", 111, "release"), now = { nowMs })

        transport.eventsOk = false
        assertFalse(engine.setEnabled(false))
        assertEquals(TelemetryConsent.DISABLED, store.consent())
        assertEquals("opt_out", store.pendingEvents().single().name)
        assertEquals(1, transport.events.size)

        transport.eventsOk = true
        nowMs = dayTwo
        assertTrue(engine.onForeground())
        assertEquals(2, transport.events.size)
        val retried = transport.lastBatch()
        assertEquals(idA, retried.installId)
        assertEquals("opt_out", retried.events.single().name)
        assertEquals("2026-12-19T03:00:00Z", retried.events.single().occurredAt)
        assertTrue(store.pendingEvents().isEmpty())

        // 即使到了第二天，暂不开启状态也不会排入 app_active。
        nowMs = dayTwo + 3_600_000
        assertTrue(engine.onForeground())
        assertEquals(2, transport.events.size)
        assertTrue(transport.events.none { it.contains("app_active") })
    }

    @Test
    fun turningBackOnReusesSameIdentifierAndSupersedesUnsentOptOut() = runBlocking {
        val prefs = freshPrefs()
        val ids = ArrayDeque(listOf(idA, idB))
        var nowMs = dayOne
        var generated = 0
        val store = TelemetryStore(prefs, newId = { generated += 1; ids.removeFirst() }, now = { nowMs })
        val transport = FakeTransport()
        val engine = TelemetryEngine(store, transport, TelemetryVersionInfo("6.6.8", 111, "release"), now = { nowMs })

        // 首次允许：生成唯一 ID 并上报正常活跃。
        assertTrue(engine.setEnabled(true))
        assertEquals(idA, store.installId())
        assertEquals("app_active", transport.lastBatch().events.single().name)
        assertEquals(1, generated)

        // 后来关闭但网络失败：本地已切为暂不开启，队列里只有 opt_out；重新允许覆盖掉这条未发 opt_out。
        nowMs = dayOne + 120_000
        transport.eventsOk = false
        assertFalse(engine.setEnabled(false))
        assertEquals("opt_out", store.pendingEvents().single().name)
        transport.eventsOk = true
        nowMs = dayOne + 240_000
        assertTrue(engine.setEnabled(true))
        assertEquals(idA, store.installId())
        assertEquals(1, generated)
        assertEquals(TelemetryConsent.ENABLED, store.consent())
        val resumed = transport.lastBatch()
        assertEquals(idA, resumed.installId)
        assertEquals("app_active", resumed.events.single().name)
        assertEquals("2026-12-19T03:04:00Z", resumed.events.single().occurredAt)
        assertTrue(store.pendingEvents().isEmpty())
        assertTrue(transport.forgets.isEmpty())
    }

    @Test
    fun turningOffAfterActiveDropsUnsentActiveEventsAndReportsOnlyOptOutForSameId() = runBlocking {
        val prefs = freshPrefs()
        var nowMs = dayOne
        val store = TelemetryStore(prefs, newId = { idA }, now = { nowMs })
        val transport = FakeTransport()
        val engine = TelemetryEngine(store, transport, TelemetryVersionInfo("6.6.8", 111, "release"), now = { nowMs })

        assertTrue(engine.setEnabled(true))
        assertEquals(1, transport.events.size)
        // 第二天有一次尚未发出去的 app_active 积压，此时用户关闭：它不能被当作 opt_out 的批次发出去。
        nowMs = dayTwo
        transport.eventsOk = false
        assertFalse(engine.onForeground())
        assertEquals("app_active", store.pendingEvents().single().name)
        transport.eventsOk = true
        nowMs = dayTwo + 12_000
        assertTrue(engine.setEnabled(false))
        assertEquals(TelemetryConsent.DISABLED, store.consent())
        assertEquals(idA, store.installId())
        val declined = transport.lastBatch()
        assertEquals(idA, declined.installId)
        assertEquals("opt_out", declined.events.single().name)
        assertEquals(Instant.ofEpochMilli(nowMs).toString(), declined.events.single().occurredAt)
        assertEquals(3, transport.events.size)
        assertTrue(transport.events.last().contains("opt_out"))
        assertFalse(transport.events.last().contains("app_active"))
        assertTrue(store.pendingEvents().isEmpty())
        assertTrue(transport.forgets.isEmpty())
    }

    @Test
    fun legacyDisabledStateWithoutIdOnlyReportsOptOutAndRetriesOldForgetSeparately() = runBlocking {
        val prefs = freshPrefs()
        prefs.edit()
            .putString("consent", "disabled")
            .putStringSet("pending_forgets", setOf(idB))
            .commit()
        val store = TelemetryStore(prefs, newId = { idA }, now = { dayOne })
        val transport = FakeTransport()
        val engine = TelemetryEngine(store, transport, TelemetryVersionInfo("6.6.8-dev.6", 110, "dev"), now = { dayOne })

        assertTrue(engine.onForeground())
        assertEquals(idA, store.installId())
        assertEquals(TelemetryConsent.DISABLED, store.consent())
        val batch = transport.lastBatch()
        assertEquals(idA, batch.installId)
        assertEquals("opt_out", batch.events.single().name)
        assertEquals("dev", batch.channel)
        assertEquals(listOf(idB), transport.forgets.map { transport.decodeForget(it).installId })
        assertTrue(store.pendingForgets().isEmpty())
        // 新版暂不开启的通知与新生成的 ID 不进入旧版彻底删除请求。
        assertTrue(transport.forgets.none { it.contains(idA) })
    }

    @Test
    fun corruptPendingQueueIsDiscardedWithoutBlockingNewDay() {
        val prefs = freshPrefs()
        val store = TelemetryStore(prefs, newId = { idA }, now = { dayOne })
        store.enable()
        prefs.edit().putString("events", "{broken").putString("last_queued_day", "2026-12-19").commit()
        assertTrue(store.pendingEvents().isEmpty())
        assertTrue(store.enqueueDailyActive(occurredAtMs = dayOne))
        assertEquals(1, store.pendingEvents().size)
    }

    private class FakeTransport : TelemetryTransport {
        var eventsOk = true
        var forgetOk = true
        val events = mutableListOf<String>()
        val forgets = mutableListOf<String>()

        override suspend fun postEvents(json: String): Boolean {
            events += json
            return eventsOk
        }

        override suspend fun postForget(json: String): Boolean {
            forgets += json
            return forgetOk
        }

        fun lastBatch(): TelemetryBatch =
            Json { ignoreUnknownKeys = true }.decodeFromString<TelemetryBatch>(events.last())

        fun lastForget(): TelemetryForgetRequest =
            Json { ignoreUnknownKeys = true }.decodeFromString<TelemetryForgetRequest>(forgets.last())

        fun decodeForget(json: String): TelemetryForgetRequest =
            Json { ignoreUnknownKeys = true }.decodeFromString<TelemetryForgetRequest>(json)
    }
}
