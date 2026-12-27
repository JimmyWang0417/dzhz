package com.xjtu.toolbox.archive

import com.xjtu.toolbox.platform.PREFIX
import kotlinx.browser.localStorage

/** web 侧的 store 投影（只读）。 */
actual fun archiveDataRoot(): String? = null

actual fun archiveStoreBackend(): ArchiveStoreBackend = WebStoreBackend

private object WebStoreBackend : ArchiveStoreBackend {

    override fun storeNames(): List<String> {
        val names = linkedSetOf<String>()
        for (i in 0 until localStorage.length) {
            val key = localStorage.key(i) ?: continue
            if (!key.startsWith(PREFIX)) continue
            val store = key.removePrefix(PREFIX).substringBefore('.')
            if (store.isNotEmpty()) names += store
        }
        return names.sorted()
    }

    override fun readAllStores(): List<StoreSnapshot> {
        // localStorage.key 是跨 Wasm 边界的同步调用。一次分组，保留各店内原始键序和后缀。
        val groups = mutableMapOf<String, MutableMap<String, StoreValue>>()
        for (i in 0 until localStorage.length) {
            val key = localStorage.key(i) ?: continue
            if (!key.startsWith(PREFIX)) continue
            val separator = key.indexOf('.', PREFIX.length)
            if (separator <= PREFIX.length) continue
            val name = key.substring(PREFIX.length, separator)
            val values = groups.getOrPut(name) { linkedMapOf() }
            val raw = localStorage.getItem(key) ?: continue
            values[key.substring(separator + 1)] = inferValue(raw)
        }
        return groups.keys.sorted().map { ArchiveCodec.normalizeWrittenAt(it, groups.getValue(it)) }
    }

    override fun readStore(rawName: String): StoreSnapshot? {
        val prefix = "$PREFIX$rawName."
        val keys = linkedMapOf<String, StoreValue>()
        var found = false
        for (i in 0 until localStorage.length) {
            val key = localStorage.key(i) ?: continue
            if (!key.startsWith(prefix)) continue
            found = true
            val k = key.removePrefix(prefix)
            val value = localStorage.getItem(key) ?: continue
            keys[k] = inferValue(value)
        }
        if (!found) return null
        return ArchiveCodec.normalizeWrittenAt(rawName, keys)
    }
}

/**
 * web：本端存的全是字符串，`b`/`i` 反推，其余是 `s`。
 * 带逗号的不猜成集合：整份 JSON 也带逗号，当集合写进档案会去重、排序，再也拼不回来。真集合由 `StoreArchive` 按声明还原。
 */
private fun inferValue(raw: String): StoreValue {
    raw.toBooleanStrictOrNull()?.let { return StoreValue.B(it) }
    raw.toIntOrNull()?.takeIf { it.toString() == raw }?.let { return StoreValue.I(it) }
    return StoreValue.S(raw)
}
