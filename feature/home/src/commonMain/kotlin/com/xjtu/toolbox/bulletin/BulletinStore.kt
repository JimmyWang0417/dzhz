package com.xjtu.toolbox.bulletin

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.*
import kotlin.time.Clock

/** 公告本地状态：上次成功的 JSON 缓存、已关闭 / 已确认的 id。 */
class BulletinStore internal constructor(
    private val prefs: KeyValueStore,
    private val cacheKey: String = KEY_CACHE,
) {
    constructor(cacheKey: String = KEY_CACHE) : this(keyValueStore(PREFS), cacheKey)

    var cachedJson: String?
        get() = prefs.getString(cacheKey)
        internal set(value) {
            prefs.putString(cacheKey, value)
        }

    data class Feed(val items: List<Bulletin>, val history: List<Bulletin>)

    /** 所有入口共用请求顺序。后发请求已应用时，晚到的旧响应不能恢复被撤回的公告。 */
    suspend fun refreshFeed(
        version: String,
        versionCode: Int? = null,
        commit: (() -> Unit) -> Unit = { it() },
        fetch: suspend () -> String?,
    ): Feed? {
        val request = synchronizedBlock(historyLock) { ++issued }
        val raw = fetch() ?: return null
        return withContext(Dispatchers.Default) {
            var result: Feed? = null
            commit {
                synchronizedBlock(historyLock) {
                    if (request <= (applied[cacheKey] ?: 0L)) return@synchronizedBlock
                    // A host with a separate feedback feed must not replace home content or withdraw its archive.
                    val feed = if (cacheKey == KEY_CACHE) {
                        mergeHistory(raw, version, versionCode)
                    } else {
                        BulletinRules.parseFeedOrNull(raw)?.let {
                            persist(cacheKey, raw)
                            Feed(it, emptyList())
                        }
                    } ?: return@synchronizedBlock
                    applied[cacheKey] = request
                    result = feed
                }
            }
            result
        }
    }

    fun cachedHistory(version: String, versionCode: Int?, hasUpdater: Boolean = true): List<Bulletin> =
        synchronizedBlock(historyLock) {
            if (cacheKey != KEY_CACHE) emptyList()
            else mergeHistory(null, version, versionCode)?.history.orEmpty().forHistoryHost(hasUpdater)
        }

    /** Resolve an inline history route without migrating the cache or rewriting home state. */
    fun peekArchived(hasUpdater: Boolean = true): List<Bulletin> = synchronizedBlock(historyLock) {
        if (cacheKey != KEY_CACHE) return@synchronizedBlock emptyList()
        val now = Clock.System.now()
        val saved = prefs.getString(KEY_HISTORY)
        val withdrawn = withdrawnIds(saved) + withdrawnIds(cachedJson)
        saved?.let(BulletinRules::parsePayload).orEmpty()
            .filter { it.id !in withdrawn && it.active && !it.isPoll && !it.synthesized && it.startsAt?.let { start -> start <= now } != false }
            .forHistoryHost(hasUpdater)
    }

    /** Saved detail routes can still contain text after their archive entry has been removed. */
    fun isWithdrawn(id: String): Boolean = synchronizedBlock(historyLock) {
        cacheKey == KEY_CACHE &&
            (id in withdrawnIds(prefs.getString(KEY_HISTORY)) || id in withdrawnIds(cachedJson))
    }

    private fun mergeHistory(raw: String?, version: String, versionCode: Int?): Feed? {
        val now = Clock.System.now()
        val saved = prefs.getString(KEY_HISTORY)
        val previous = cachedJson
        val cachedWithdrawals = withdrawnIds(previous)
        val savedWithdrawals = withdrawnIds(saved)
        val incomingWithdrawals = withdrawnIds(raw)
        val withdrawn = (savedWithdrawals + cachedWithdrawals).toMutableSet()
        val archive = runCatching { saved?.let(BulletinRules::parsePayload) }.getOrNull()
            .orEmpty().associateByTo(linkedMapOf()) { it.id }
        // 仅迁移旧缓存时用本机关闭 / 确认记录证明先前版本适用过。
        val seen = if (saved == null) dismissedIds + ackedIds else emptySet()

        fun merge(json: String, explicit: Set<String>, legacy: Boolean): List<Bulletin>? {
            val feed = BulletinRules.parseFeedOrNull(json) ?: return null
            if (!legacy) {
                // A later active publication may reuse the ID. Within one feed, withdrawal wins.
                feed.filter { it.active && it.id !in explicit }.forEach { withdrawn.remove(it.id) }
            }
            withdrawn += explicit
            val excluded = feed.filter {
                !it.supportsHistoryVersion(versionCode) || !it.active || it.isPoll || it.synthesized || it.startsAt?.let { start -> start > now } == true
            }.mapTo(mutableSetOf()) { it.id }
            excluded += withdrawn
            excluded.forEach(archive::remove)
            if (legacy) feed.filter { it.id in seen && it.id !in excluded }.forEach { archive[it.id] = it }
            for (notice in bulletinHistory(feed, version, versionCode, now)) {
                if (notice.id !in excluded) archive[notice.id] = notice
            }
            return feed.filterNot { it.id in withdrawn }
        }

        // 刷新时不将旧源里后来才到发布时间、却已不在新源的条目补进历史。
        if (saved == null || raw == null) previous?.let { merge(it, cachedWithdrawals, legacy = true) }
        val items = if (raw == null) emptyList() else merge(raw, incomingWithdrawals, legacy = false) ?: return null
        withdrawn.forEach(archive::remove)
        // 只存展示字段，不把过期升级动作、投票或其他收纳消息重新送进首页。
        val snapshot = buildJsonArray {
            for (item in archive.values) addJsonObject {
                put("id", item.id)
                put("title", item.title)
                put("body", item.body)
                put("level", item.level.name)
                item.url?.let { put("url", it) }
                item.forceBelow?.let { put("forceBelow", it) }
                item.startsAt?.let { put("startsAt", it.toString()) }
                item.endsAt?.let { put("endsAt", it.toString()) }
            }
            for (id in withdrawn.sorted()) addJsonObject {
                put("id", id)
                put("active", false)
            }
        }.toString()
        val savedSnapshot = snapshot == saved || persist(KEY_HISTORY, snapshot)
        // If the archive write failed, keep the last feed when it contains the only record
        // of a withdrawal omitted by the new feed.
        val losesWithdrawal = cachedWithdrawals.any {
            it in withdrawn && it !in savedWithdrawals && it !in incomingWithdrawals
        }
        if (raw != null && (savedSnapshot || !losesWithdrawal)) persist(KEY_CACHE, raw)
        val history = archive.values.filter { it.startsAt?.let { start -> start <= now } != false }
            .sortedByDescending { it.startsAt }
        return Feed(items, history)
    }

    private fun persist(key: String, value: String): Boolean =
        try {
            prefs.putString(key, value)
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // 磁盘写入失败不应阻止显示已读取的公告和后续联网刷新。
            false
        }

    private fun withdrawnIds(raw: String?): Set<String> =
        raw?.let(::feedRows)?.mapNotNullTo(mutableSetOf(), BulletinRules::withdrawnId).orEmpty()

    private fun feedRows(raw: String): JsonArray? {
        val root = runCatching { AppJson.parseToJsonElement(raw) }.getOrNull()
        return root as? JsonArray ?: (root as? JsonObject)?.get("bulletins") as? JsonArray
    }

    val dismissedIds: Set<String>
        get() = prefs.getStringSet(KEY_DISMISSED) ?: emptySet()

    val ackedIds: Set<String>
        get() = prefs.getStringSet(KEY_ACKED) ?: emptySet()

    fun dismiss(id: String) {
        val next = dismissedIds + id
        prefs.putStringSet(KEY_DISMISSED, next)
    }

    fun ack(id: String) {
        val next = ackedIds + id
        prefs.putStringSet(KEY_ACKED, next)
    }

    fun snooze(id: String) {
        snoozedIds += id
    }

    fun peekCached(): List<Bulletin> = synchronizedBlock(historyLock) {
        val json = cachedJson ?: return@synchronizedBlock emptyList()
        val items = BulletinRules.parsePayload(json)
        if (cacheKey != KEY_CACHE) return@synchronizedBlock items
        val withdrawn = withdrawnIds(prefs.getString(KEY_HISTORY)) + withdrawnIds(json)
        items.filterNot { it.id in withdrawn }
    }

    /** 这台设备在某个投票里选了什么（反馈页显示「你投了」）；没投过返回 null。 */
    fun myVote(id: String): List<String>? =
        prefs.getString(KEY_VOTE_PREFIX + id)?.split(VOTE_SEP)?.filter { it.isNotEmpty() }

    /** 记下投票并标为已答（首页不再提示）。 */
    fun recordVote(id: String, selected: List<String>) {
        prefs.putString(KEY_VOTE_PREFIX + id, selected.joinToString(VOTE_SEP))
        ack(id)
    }

    companion object {
        private const val PREFS = "bulletin_store"
        private val historyLock = Any()
        private var issued = 0L
        private val applied = mutableMapOf<String, Long>()
        private const val KEY_HISTORY = "notice_history_v1"
        private const val KEY_CACHE = "cached_json"
        private const val KEY_DISMISSED = "dismissed_ids"
        private const val KEY_ACKED = "acked_ids"
        private const val KEY_VOTE_PREFIX = "vote_"
        private const val VOTE_SEP = "\u001F"

        private val snoozedIds: MutableSet<String> = mutableSetOf()

        fun sessionSnoozedIds(): Set<String> = snoozedIds.toSet()
    }
}
