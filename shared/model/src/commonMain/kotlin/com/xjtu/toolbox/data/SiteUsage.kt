package com.xjtu.toolbox.data

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.settings.SettingsStore
import kotlin.math.pow
import kotlin.time.Clock

/**
 * 常用站点：每次打开时，分数先按时间衰减（半衰期 [HALF_LIFE_MS]）再加 1，一个数同时反映「最近」和「常用」。
 * 编码成 `siteKey:分数:时刻` 逗号串存盘。
 */
object SiteUsage {
    const val HALF_LIFE_MS = 7 * 24 * 60 * 60 * 1000L
    private const val MAX_SITES = 12

    data class Entry(val score: Double, val at: Long)

    fun decode(raw: String?): Map<String, Entry> = raw.orEmpty().split(',').mapNotNull { item ->
        val parts = item.split(':')
        val score = parts.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
        val at = parts.getOrNull(2)?.toLongOrNull() ?: return@mapNotNull null
        parts[0].takeIf { it.isNotBlank() }?.let { it to Entry(score, at) }
    }.toMap()

    fun encode(entries: Map<String, Entry>): String =
        entries.entries.joinToString(",") { (key, entry) -> "$key:${encodeScore(entry.score)}:${entry.at}" }

    /** 沿用 APK 的小数点、三位小数和 HALF_UP 舍入。 */
    private fun encodeScore(score: Double): String {
        val text = score.toString()
        if (!score.isFinite()) return text
        val sign = if (text.startsWith('-')) "-" else ""
        val unsigned = text.removePrefix("-")
        val exponentIndex = unsigned.indexOf('e', ignoreCase = true)
        val mantissa = if (exponentIndex < 0) unsigned else unsigned.substring(0, exponentIndex)
        val exponent = if (exponentIndex < 0) 0 else unsigned.substring(exponentIndex + 1).toInt()
        val point = mantissa.indexOf('.').takeIf { it >= 0 } ?: mantissa.length
        val digits = mantissa.replace(".", "")
        val cut = point + exponent + 3
        if (cut < 0) return "${sign}0.000"

        // 多留一位进位，避免用整数承载历史记录中任意大小的分数。
        val scaled = ("0" + digits.take(cut).padEnd(cut, '0')).toCharArray()
        if ((digits.getOrNull(cut) ?: '0') >= '5') {
            var index = scaled.lastIndex
            while (scaled[index] == '9') {
                scaled[index] = '0'
                index--
            }
            scaled[index]++
        }
        val rounded = scaled.concatToString().trimStart('0').padStart(4, '0')
        return "$sign${rounded.dropLast(3)}.${rounded.takeLast(3)}"
    }

    fun scoreAt(entry: Entry, now: Long): Double =
        entry.score * 0.5.pow((now - entry.at).coerceAtLeast(0) / HALF_LIFE_MS.toDouble())

    fun record(entries: Map<String, Entry>, siteKey: String, now: Long): Map<String, Entry> {
        val next = entries + (siteKey to Entry((entries[siteKey]?.let { scoreAt(it, now) } ?: 0.0) + 1, now))
        return next.entries.sortedByDescending { scoreAt(it.value, now) }.take(MAX_SITES).associate { it.key to it.value }
    }

    fun top(entries: Map<String, Entry>, n: Int, now: Long): List<String> =
        entries.entries.sortedByDescending { scoreAt(it.value, now) }.take(n).map { it.key }
}

/** 两端共用的站点使用记录。沿用 app_settings 的原始键，读取时兼容旧排序。 */
class SiteUsageStore(
    private val store: KeyValueStore = keyValueStore(SettingsStore.APP_SETTINGS_FILE),
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    fun recordSiteUse(type: LoginType) = recordSiteUse(type.siteKey())

    fun recordSiteUse(siteKey: String) {
        if (siteKey.isBlank()) return
        synchronizedBlock(lock) {
            val now = nowMillis()
            val next = SiteUsage.record(read(now), siteKey, now)
            store.putString(KEY_SITE_USAGE, SiteUsage.encode(next))
            if (store.contains(KEY_RECENT_SITES)) store.remove(KEY_RECENT_SITES)
        }
    }

    fun topSites(n: Int): List<String> = synchronizedBlock(lock) {
        val now = nowMillis()
        SiteUsage.top(read(now), n, now)
    }

    private fun read(now: Long): Map<String, SiteUsage.Entry> {
        store.getString(KEY_SITE_USAGE)?.let { return SiteUsage.decode(it) }
        val legacy = store.getString(KEY_RECENT_SITES)?.split(',')?.filter { it.isNotBlank() }.orEmpty()
        return legacy.withIndex().associate { (index, key) ->
            key to SiteUsage.Entry((legacy.size - index).toDouble(), now)
        }
    }

    private companion object {
        val lock = Any()
        const val KEY_SITE_USAGE = "site_usage"
        const val KEY_RECENT_SITES = "recent_site_keys"
    }
}
