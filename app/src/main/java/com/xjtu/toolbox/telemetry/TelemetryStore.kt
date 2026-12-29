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
 * 遥测在本机的全部状态：是否允许正常统计、匿名安装 ID、未发送事件队列、旧版遗留的删除请求。 // l10n-ignore
 *
 * 存在单独的 `telemetry` SharedPreferences 中，云备份和设备迁移规则必须排除该文件。
 * 安装 ID 在允许和暂不开启之间保持不变：
 * - 允许：只排入每自然日一条 app_active；
 * - 暂不开启/关闭：丢弃未发的活跃事件，改为排队一条 opt_out，停止活跃与版本统计；
 * - 之后重新开启：沿用同一 ID 排入 app_active，由服务端把状态从 declined 转回 active。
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

    /**
     * 允许统计或重新开启：已有安装 ID 必须沿用，不能把同一人重新算成一个新安装。
     * 首次允许才生成随机 ID；未发送的 opt_out 和旧活跃事件一并作废，从当前这次允许重新开始。
     */
    fun enable() {
        if (isEnabled() && installId() != null) return
        val id = installId() ?: newId().also {
            require(INSTALL_ID_RE.matches(it)) { "遥测安装 ID 格式不合法" } // l10n-ignore
        }
        check(
            prefs.edit()
                .putString(KEY_CONSENT, TelemetryConsent.ENABLED.wireValue)
                .putString(KEY_INSTALL_ID, id)
                .remove(KEY_EVENTS)
                .remove(KEY_LAST_QUEUED_DAY)
                .commit()
        ) { "遥测设置写入失败" } // l10n-ignore
    }

    /**
     * 首次暂不开启或从开启切到暂不开启。
     *
     * - 生成/沿用独立随机安装 ID 并保留在本机，后续重新开启必须复用；
     * - 丢弃所有未发送的 app_active，绝不在拒绝后补发活跃；
     * - 只排队一条 opt_out，带当前版本/渠道的随机事件 ID，服务端据此计当前暂不开启人数；
     * - 已处于暂不开启（旧版未上报或本次请求尚未成功）时保持原队列，不重复重建/刷新事件。
     *
     * 说明：这里不再调用彻底删除接口；用户主动暂不开启需要保留匿名 ID 来区分并计数这个人。
     */
    fun recordDeclined(
        occurredAtMs: Long = now(),
        eventId: String = randomTelemetryId(),
    ): Boolean {
        if (consent() == TelemetryConsent.DISABLED && installId() != null) return false
        require(EVENT_ID_RE.matches(eventId)) { "遥测事件 ID 格式不合法" } // l10n-ignore
        val id = installId() ?: newId().also {
            require(INSTALL_ID_RE.matches(it)) { "遥测安装 ID 格式不合法" } // l10n-ignore
        }
        val event = TelemetryEvent(
            id = eventId,
            name = TELEMETRY_EVENT_OPT_OUT,
            occurredAt = Instant.ofEpochMilli(occurredAtMs).toString(),
        )
        check(
            prefs.edit()
                .putString(KEY_CONSENT, TelemetryConsent.DISABLED.wireValue)
                .putString(KEY_INSTALL_ID, id)
                .putString(KEY_EVENTS, telemetryJson.encodeToString(listOf(event)))
                .remove(KEY_LAST_QUEUED_DAY)
                .commit()
        ) { "遥测设置写入失败" } // l10n-ignore
        return true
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
        require(EVENT_ID_RE.matches(eventId)) { "遥测事件 ID 格式不合法" } // l10n-ignore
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
        ) { "遥测队列写入失败" } // l10n-ignore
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
