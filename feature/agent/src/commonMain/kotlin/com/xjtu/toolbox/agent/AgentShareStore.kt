package com.xjtu.toolbox.agent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.nav.SharedMaterialText
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.singletonState
import kotlinx.serialization.Serializable
import kotlin.time.Clock

@Serializable
data class AgentSharedMaterial(
    val id: Long,
    val text: String,
    val images: List<String> = emptyList(),
    val updatedAt: Long,
)

class AgentShareStore(
    private val prefs: KeyValueStore,
    private val deleteImages: (List<String>) -> Unit = {},
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val withOwner: (() -> Unit) -> Unit = { it() },
    val sessionOnly: Boolean = false,
) {
    constructor(accountId: String?, temporary: () -> KeyValueStore, withOwner: (() -> Unit) -> Unit) :
        this(accountPreferences(accountId) ?: temporary(), withOwner = withOwner, sessionOnly = !persistent(accountId))

    // 读取也可能触发过期清理。一次操作在同一账号和存储快照内完成，提交后再删除附件。
    private fun <T> transaction(stale: T, action: (MutableList<String>) -> T): T {
        var result = stale
        withOwner {
            val dropped = mutableListOf<String>()
            result = prefs.withFreshSnapshot { action(dropped) }
            // 写入已提交。旧附件清理失败不能让调用方误删已入库的新图。
            if (dropped.isNotEmpty()) try {
                deleteImages(dropped)
            } catch (_: Exception) {
                // 旧文件可能已被移除，材料索引仍以已提交的版本为准。
            }
        }
        return result
    }

    fun all(): List<AgentSharedMaterial> = transaction(emptyList(), ::load)

    private fun load(dropped: MutableList<String>): List<AgentSharedMaterial> {
        val raw = prefs.getString(KEY) ?: return emptyList()
        val saved = try {
            AppJson.decodeFromString<List<AgentSharedMaterial>>(raw)
        } catch (_: IllegalArgumentException) {
            // A damaged index must not break composition or authorize deleting attachments.
            return emptyList()
        }
        val cutoff = now() - EXPIRY_MS
        val kept = saved.filter { it.updatedAt > cutoff }.sortedByDescending { it.updatedAt }
            .distinctBy { it.id }.take(MAX_ITEMS)
        if (kept != saved) {
            write(kept)
            dropped += saved.flatMap { it.images } - kept.flatMap { it.images }.toSet()
        }
        return kept
    }

    fun add(text: String, images: List<String> = emptyList()): AgentSharedMaterial? {
        if (text.isBlank() && images.isEmpty()) return null
        return transaction(null) { dropped ->
            val saved = load(dropped)
            val stamp = maxOf(now(), (saved.maxOfOrNull { maxOf(it.id, it.updatedAt) } ?: 0L) + 1)
            val item = AgentSharedMaterial(stamp, SharedMaterialText.limit(text.trim()), images.take(AgentVision.MAX_IMAGES_PER_MESSAGE), stamp)
            val next = listOf(item) + saved
            val kept = next.take(MAX_ITEMS)
            write(kept)
            dropped += images.drop(AgentVision.MAX_IMAGES_PER_MESSAGE)
            dropped += next.drop(MAX_ITEMS).flatMap { it.images }
            dropped.removeAll(kept.flatMap { it.images }.toSet())
            item
        }
    }

    fun touch(id: Long, text: String) { edit(id, text, null) { true } }

    fun remove(id: Long) { edit(id, null, null) { true } }

    /** 面板可能在切号或材料过期后才收到点击。只操作用户实际预览的那一版。 */
    internal fun editVisible(item: AgentSharedMaterial, text: String?, current: () -> Boolean): Boolean =
        edit(item.id, text, item, current)

    private fun edit(id: Long, text: String?, expected: AgentSharedMaterial?, current: () -> Boolean): Boolean =
        transaction(false) { dropped ->
            if (!current()) return@transaction false
            val saved = load(dropped)
            val item = saved.firstOrNull { it.id == id } ?: return@transaction false
            if ((expected != null && expected != item) || !current()) return@transaction false
            val remaining = saved.filterNot { it.id == id }
            if (text == null) {
                write(remaining)
                dropped += item.images - remaining.flatMap { it.images }.toSet()
            } else {
                val stamp = maxOf(now(), saved.first().updatedAt + 1)
                write(listOf(item.copy(text = SharedMaterialText.limit(text), updatedAt = stamp)) + remaining)
            }
            current()
        }

    private fun write(items: List<AgentSharedMaterial>) { prefs.putStringDurably(KEY, AppJson.encodeToString(items)) }

    companion object {
        private fun persistent(accountId: String?) = !accountId.isNullOrBlank() && accountId != DEMO_ACCOUNT_ID

        /** 与删除账号时使用同一命名空间。访客及演示不打开个人材料库。 */
        fun accountPreferences(accountId: String?): KeyValueStore? {
            if (accountId == null || !persistent(accountId)) return null
            return keyValueStore(AccountPreferences.stores("agent_shares", accountId).single(), retainCorruptCopy = false)
        }

        internal fun nextExpiryDelay(items: List<AgentSharedMaterial>, now: Long): Long? =
            items.minOfOrNull { it.updatedAt }?.let { (EXPIRY_MS - (now - it)).coerceIn(0L, EXPIRY_MS) }

        private const val KEY = "materials"
        const val MAX_ITEMS = 30
        const val EXPIRY_MS = 7 * 24 * 60 * 60 * 1000L
    }
}

object AgentShareInbox {
    var generation by singletonState { mutableIntStateOf(0) }
        private set
    var pendingOpen = false
        private set

    /** True transfers ownership of imported attachments, including when the page has since closed. */
    fun receive(
        store: () -> AgentShareStore,
        text: String,
        images: List<String> = emptyList(),
        current: () -> Boolean = { true },
        onError: (String) -> Unit = { com.xjtu.toolbox.platform.showBriefMessage(it) },
    ): Boolean {
        if (!current()) return false
        val saved = try {
            store().add(text, images) != null
        } catch (_: Exception) {
            if (current()) onError("分享材料保存失败，请重试")
            false
        }
        if (saved && current()) {
            pendingOpen = true
            generation++
        }
        return saved
    }
    fun received() { pendingOpen = true; generation++ }
    fun consumeOpen() { pendingOpen = false }
}

internal fun sharePrivacyHints(text: String): List<String> = personalDataHints(text) + listOfNotNull(
    "密码或验证码".takeIf { Regex("验证码|密码|口令|(?i:password|secret|token)\\s*[:=]").containsMatchIn(text) },
)
