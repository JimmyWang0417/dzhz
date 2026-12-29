package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** Private, account-scoped target for a system notification. Public deep links never encode this data. */
class LmsNoticeHandoff(
    private val store: KeyValueStore,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val newToken: () -> String = { Uuid.random().toString() },
) {
    @Serializable
    private data class Entry(val routeId: String, val inboxIds: List<String>, val expiresAt: Long)

    data class Target(val route: AppRoute.Lms, val inboxIds: List<String>)

    fun save(route: AppRoute.Lms, inboxIds: List<String>, recipient: String?): String {
        require(!recipient.isNullOrBlank()) { "LMS notice missing recipient account" }
        require(inboxIds.isNotEmpty() && inboxIds.size <= 64 && inboxIds.all {
            it.startsWith("lms:ntf:") && it.length <= 256
        }) { "LMS notice missing valid inbox item" }
        val token = newToken().also { require(TOKEN.matches(it)) }
        val value = Json.encodeToString(Entry(route.id, inboxIds.distinct(), nowMs() + TTL_MS))
        store.withFreshSnapshot { store.putStringDurably(key(token), value) }
        return "$URI$token"
    }

    /** Consume exactly once. Invalid, expired, wrong-owner, or malformed values are never followed. */
    fun consume(token: String): Target? {
        if (!TOKEN.matches(token)) return null
        return store.withFreshSnapshot {
            val storageKey = key(token)
            val raw = store.getString(storageKey) ?: return@withFreshSnapshot null
            store.putStringDurably(storageKey, null)
            val entry = runCatching { Json.decodeFromString<Entry>(raw) }.getOrNull() ?: return@withFreshSnapshot null
            if (entry.expiresAt <= nowMs() || entry.inboxIds.isEmpty() || entry.inboxIds.size > 64 ||
                entry.inboxIds.any { it.length > 256 || !it.startsWith("lms:ntf:") })
                return@withFreshSnapshot null
            val route = appRouteOf(entry.routeId) as? AppRoute.Lms ?: return@withFreshSnapshot null
            if (route == AppRoute.Lms()) return@withFreshSnapshot null
            Target(route, entry.inboxIds.distinct())
        }
    }

    fun discard(token: String) {
        if (TOKEN.matches(token)) store.withFreshSnapshot { store.putStringDurably(key(token), null) }
    }

    private fun key(token: String) = "notice_$token"

    companion object {
        const val URI = "xjtu://lms?handoff="
        private const val TTL_MS = 24L * 60 * 60 * 1000
        private val TOKEN = Regex("[0-9a-fA-F-]{36}")

        fun forOwner(owner: String?) = LmsNoticeHandoff(
            keyValueStore("lms_notice_handoff_${AccountContext.scheduleSuffix(owner)}", retainCorruptCopy = false),
        )

        fun tokenFromUri(uri: String): String? {
            if (!uri.startsWith(URI) || uri.length != URI.length + 36) return null
            return uri.removePrefix(URI).takeIf(TOKEN::matches)
        }
    }
}
