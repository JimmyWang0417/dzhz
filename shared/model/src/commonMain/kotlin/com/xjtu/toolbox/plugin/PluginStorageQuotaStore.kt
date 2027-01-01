package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.WRITTEN_AT_SUFFIX
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.stageSnapshotDurably
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.platform.withFreshSnapshot

/**
 * Isolated multi-key `cap.storage` store backed by [KeyValueStore] with a strict UTF-8 byte
 * quota across all keys and values combined (default 1 MiB per plugin).
 *
 * Disabling a plugin must keep this store intact; call [clear] only on uninstall.
 */
class PluginStorageQuotaStore(
    val pluginId: String,
    storeFactory: (storeName: String) -> KeyValueStore = { name -> keyValueStore(name) },
    val maxTotalBytes: Int = MAX_TOTAL_BYTES,
) {
    init {
        require(PLUGIN_ID_PATTERN.matches(pluginId)) { "Invalid pluginId: $pluginId" }
        require(maxTotalBytes > 0) { "maxTotalBytes must be positive" }
    }

    val storeName: String = storeNameFor(pluginId)
    private val slot0: KeyValueStore = storeFactory(storeName)
    private val slot1: KeyValueStore = storeFactory(slotStoreNameFor(pluginId, 1))
    private val metaStore: KeyValueStore = storeFactory(metaStoreNameFor(pluginId))
    private val lock = Any()

    fun read(key: String): String? {
        validateKey(key)
        return synchronizedBlock(lock) {
            val active = activeStoreLocked()
            active.withFreshSnapshot { active.getString(key) }
        }
    }

    fun write(key: String, value: String) {
        validateKey(key)
        val newEntryBytes = utf8Size(key).toLong() + utf8Size(value).toLong()
        synchronizedBlock(lock) {
            val active = activeStoreLocked()
            active.withFreshSnapshot {
                val currentTotal = usedBytesLocked(active).toLong()
                val existing = active.getString(key)
                val existingBytes = if (existing != null) utf8Size(key).toLong() + utf8Size(existing).toLong() else 0L
                val projected = currentTotal - existingBytes + newEntryBytes
                require(projected <= maxTotalBytes.toLong()) {
                    "Plugin storage quota exceeded: $projected > $maxTotalBytes bytes"
                }
                active.putStringDurably(key, value)
            }
        }
    }

    fun remove(key: String) {
        validateKey(key)
        synchronizedBlock(lock) {
            val active = activeStoreLocked()
            active.withFreshSnapshot { active.remove(key) }
        }
    }

    fun keys(): List<String> = synchronizedBlock(lock) {
        val active = activeStoreLocked()
        active.withFreshSnapshot { userKeysLocked(active).sorted() }
    }

    fun usedBytes(): Int = synchronizedBlock(lock) {
        val active = activeStoreLocked()
        active.withFreshSnapshot { usedBytesLocked(active) }
    }

    /**
     * Atomically replaces or merges [entries] using a two-slot staging pointer so the active
     * snapshot stays untouched if any durable write fails mid-import.
     */
    fun importEntries(entries: Map<String, String>, replace: Boolean) {
        entries.keys.forEach(::validateKey)
        synchronizedBlock(lock) {
            val currentSlot = currentSlotIndexLocked()
            val cur = slotStore(currentSlot)
            val nextSlot = if (currentSlot == 0) 1 else 0
            val staging = slotStore(nextSlot)
            val target = buildTargetSnapshot(cur, entries, replace)
            val totalBytes = snapshotBytes(target)
            require(totalBytes <= maxTotalBytes.toLong()) {
                "Plugin storage quota exceeded: $totalBytes > $maxTotalBytes bytes"
            }
            stageSnapshot(staging, target)
            metaStore.withFreshSnapshot { metaStore.putStringDurably(META_SLOT_KEY, nextSlot.toString()) }
            runCatching { durablyClearSlot(cur) }
        }
    }

    /** Removes all data for this plugin across both slots. Call only when uninstalling, not on disable. */
    fun clear() {
        synchronizedBlock(lock) {
            slot0.withFreshSnapshot { slot0.clear() }
            slot1.withFreshSnapshot { slot1.clear() }
            metaStore.withFreshSnapshot { metaStore.clear() }
        }
    }

    private fun currentSlotIndexLocked(): Int =
        metaStore.withFreshSnapshot { if (metaStore.getString(META_SLOT_KEY) == "1") 1 else 0 }

    private fun activeStoreLocked(): KeyValueStore = slotStore(currentSlotIndexLocked())

    private fun slotStore(index: Int): KeyValueStore = if (index == 1) slot1 else slot0

    private fun buildTargetSnapshot(
        cur: KeyValueStore,
        entries: Map<String, String>,
        replace: Boolean,
    ): Map<String, String> {
        if (replace) return LinkedHashMap(entries)
        val merged = LinkedHashMap<String, String>()
        cur.withFreshSnapshot {
            for (key in userKeysLocked(cur)) {
                cur.getString(key)?.let { merged[key] = it }
            }
        }
        merged.putAll(entries)
        return merged
    }

    private fun snapshotBytes(target: Map<String, String>): Long {
        var total = 0L
        for ((k, v) in target) {
            total += utf8Size(k).toLong() + utf8Size(v).toLong()
        }
        return total
    }

    private fun stageSnapshot(staging: KeyValueStore, target: Map<String, String>) {
        staging.withFreshSnapshot { staging.stageSnapshotDurably(target) }
    }

    private fun durablyClearSlot(slot: KeyValueStore) {
        slot.withFreshSnapshot { slot.stageSnapshotDurably(emptyMap()) }
    }

    private fun userKeysLocked(store: KeyValueStore): Set<String> =
        store.keys().filterNotTo(mutableSetOf()) { it.endsWith(WRITTEN_AT_SUFFIX) }

    private fun usedBytesLocked(store: KeyValueStore): Int {
        var total = 0L
        for (key in userKeysLocked(store)) {
            val value = store.getString(key) ?: continue
            total += utf8Size(key).toLong() + utf8Size(value).toLong()
        }
        return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun validateKey(key: String) {
        require(isValidKey(key)) { "Invalid storage key" }
    }

    private fun utf8Size(text: String): Int = text.encodeToByteArray().size

    companion object {
        const val MAX_TOTAL_BYTES: Int = 1024 * 1024
        const val STORE_PREFIX: String = "plugin_kv_"
        private const val SLOT0_ROLE: String = "s0"
        private const val SLOT1_ROLE: String = "s1"
        private const val META_ROLE: String = "m"
        private const val META_SLOT_KEY: String = "slot"

        fun isValidKey(key: String): Boolean =
            key.isNotEmpty() && !key.endsWith(WRITTEN_AT_SUFFIX) && key.none { it.isISOControl() }

        private fun roleStoreNameFor(role: String, pluginId: String): String {
            require(PLUGIN_ID_PATTERN.matches(pluginId)) { "Invalid pluginId: $pluginId" }
            return "$STORE_PREFIX$role-${pluginId.replace('.', '-')}"
        }

        /**
         * Collision-free, injective primary store name using a fixed role prefix disjoint from the
         * encoded plugin ID. Replacing `.` with `-` (disallowed by [PLUGIN_ID_PATTERN]) keeps Web
         * `PREFIX + name + "." + key` prefix-free and prevents any plugin ID from colliding with
         * another plugin's slot/meta tables.
         */
        fun storeNameFor(pluginId: String): String = roleStoreNameFor(SLOT0_ROLE, pluginId)

        fun slotStoreNameFor(pluginId: String, slot: Int): String {
            require(slot == 0 || slot == 1) { "Invalid storage slot: $slot" }
            return roleStoreNameFor(if (slot == 1) SLOT1_ROLE else SLOT0_ROLE, pluginId)
        }

        fun metaStoreNameFor(pluginId: String): String = roleStoreNameFor(META_ROLE, pluginId)
    }
}
