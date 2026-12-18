package com.xjtu.toolbox.telemetry

import android.content.SharedPreferences
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal val telemetryJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}

private const val KEY_CONSENT = "consent"
private const val KEY_INSTALL_ID = "install_id"
private const val KEY_EVENTS = "events"
private const val KEY_LAST_QUEUED_DAY = "last_queued_day"
private const val KEY_PENDING_FORGETS = "pending_forgets"
private const val MAX_PENDING_EVENTS = 500
private val INSTALL_ID_RE = Regex("^[0-9a-f]{32}$")
private val EVENT_ID_RE = Regex("^[0-9a-f]{32}$")
private val BEIJING_OFFSET = ZoneOffset.ofHours(8)
private val RANDOM = SecureRandom()

/** 独立随机 128 位标识（十六进制 32 位）；不是 ANDROID_ID、不是反馈用的 anonId。 */
internal fun randomTelemetryId(): String {
    val bytes = ByteArray(16)
    RANDOM.nextBytes(bytes)
    return buildString(32) {
        for (b in bytes) {
            val n = b.toInt() and 0xff
            append("0123456789abcdef"[n ushr 4])
            append("0123456789abcdef"[n and 0x0f])
        }
    }
}

/** 事件发生时刻对应的北京时间自然日，与服务端统计口径一致。 */
internal fun beijingTelemetryDay(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atOffset(BEIJING_OFFSET).toLocalDate().toString()

/**
 * 遥测在本机的全部状态：是否同意、匿名安装 ID、未发送事件队列、尚未完成的删除请求。
 *
 * 存在单独的 `telemetry` SharedPreferences 中，云备份和设备迁移规则必须排除该文件。
 * 退出开关会立即清空 ID 与队列，只留下尚未发成功的删除请求，待下次有机会再尽力送达。
 */
internal class TelemetryStore(
    private val prefs: SharedPreferences,
    private val newId: () -> String = ::randomTelemetryId,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun consent(): TelemetryConsent? = TelemetryConsent.parse(prefs.getString(KEY_CONSENT, null))

    fun isEnabled(): Boolean = consent() == TelemetryConsent.ENABLED

    fun installId(): String? = prefs.getString(KEY_INSTALL_ID, null)?.takeIf { INSTALL_ID_RE.matches(it) }

    fun pendingForgets(): Set<String> =
        prefs.getStringSet(KEY_PENDING_FORGETS, null).orEmpty().filter { INSTALL_ID_RE.matches(it) }.toSet()

    fun pendingEvents(): List<TelemetryEvent> {
        val raw = prefs.getString(KEY_EVENTS, null) ?: return emptyList()
        return runCatching {
            telemetryJson.decodeFromString<List<TelemetryEvent>>(raw).filter { EVENT_ID_RE.matches(it.id) }
        }.getOrElse {
            // 损坏的队列不应反复阻断当天的新事件。
            prefs.edit().remove(KEY_EVENTS).remove(KEY_LAST_QUEUED_DAY).commit()
            emptyList()
        }
    }

    /** 首次同意或再次开启：分配新的安装 ID，之前的事件和当日去重状态全部作废。 */
    fun enable() {
        if (isEnabled() && installId() != null) return
        val id = newId().also { require(INSTALL_ID_RE.matches(it)) { "遥测安装 ID 格式不合法" } }
        check(
            prefs.edit()
                .putString(KEY_CONSENT, TelemetryConsent.ENABLED.wireValue)
                .putString(KEY_INSTALL_ID, id)
                .remove(KEY_EVENTS)
                .remove(KEY_LAST_QUEUED_DAY)
                .commit()
        ) { "遥测设置写入失败" }
    }

    /**
     * 用户关闭：停止上报、清空本机事件和安装 ID；返回旧 ID 供立刻请求服务端删除。
     * 旧 ID 另外存入 pending_forgets，即使本次断网也能在后续启动继续重试。
     */
    fun disable(): String? {
        val oldId = installId()?.takeIf { isEnabled() }
        val pending = prefs.getStringSet(KEY_PENDING_FORGETS, null).orEmpty().toMutableSet()
        if (oldId != null) pending += oldId
        val editor = prefs.edit()
            .putString(KEY_CONSENT, TelemetryConsent.DISABLED.wireValue)
            .remove(KEY_INSTALL_ID)
            .remove(KEY_EVENTS)
            .remove(KEY_LAST_QUEUED_DAY)
        if (pending.isEmpty()) editor.remove(KEY_PENDING_FORGETS) else editor.putStringSet(KEY_PENDING_FORGETS, pending)
        check(editor.commit()) { "遥测设置写入失败" }
        return oldId
    }

    /**
     * 每个北京时间自然日只排入一条 app_active；应用切到后台再回来不会重复排队。
     * 返回 true 表示本次确实排入了一条新事件。
     */
    fun enqueueDailyActive(
        occurredAtMs: Long = now(),
        eventId: String = randomTelemetryId(),
    ): Boolean {
        if (!isEnabled() || installId() == null) return false
        require(EVENT_ID_RE.matches(eventId)) { "遥测事件 ID 格式不合法" }
        val day = beijingTelemetryDay(occurredAtMs)
        if (prefs.getString(KEY_LAST_QUEUED_DAY, null) == day) return false
        val event = TelemetryEvent(
            id = eventId,
            name = TELEMETRY_EVENT_APP_ACTIVE,
            occurredAt = Instant.ofEpochMilli(occurredAtMs).toString(),
        )
        val next = (pendingEvents() + event).takeLast(MAX_PENDING_EVENTS)
        check(
            prefs.edit()
                .putString(KEY_EVENTS, telemetryJson.encodeToString(next))
                .putString(KEY_LAST_QUEUED_DAY, day)
                .commit()
        ) { "遥测队列写入失败" }
        return true
    }

    /** 只有服务端确认接收后才移除对应事件；保留发送期间新排入的事件。 */
    fun removeEvents(ids: Set<String>): Boolean {
        if (ids.isEmpty()) return true
        val remaining = pendingEvents().filterNot { it.id in ids }
        return prefs.edit()
            .putString(KEY_EVENTS, remaining.takeIf { it.isNotEmpty() }?.let { telemetryJson.encodeToString(it) })
            .commit()
    }

    fun clearPendingForget(id: String): Boolean {
        val remaining = pendingForgets() - id
        val editor = prefs.edit()
        if (remaining.isEmpty()) editor.remove(KEY_PENDING_FORGETS) else editor.putStringSet(KEY_PENDING_FORGETS, remaining)
        return editor.commit()
    }
}
