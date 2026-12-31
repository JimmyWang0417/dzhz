@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

/**
 * 本端普通键值存储的根目录：`Application Support/xjtu-dzhz`（沙盒内、会进 iCloud 备份但用户不可见）。
 * 档案导出（`:feature:settings`）也读这里，所以对外公开。
 */
fun keyValueStoreRootPath(): String {
    val base = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
        .firstOrNull() as? String ?: "/tmp"
    val root = "$base/xjtu-dzhz"
    NSFileManager.defaultManager.createDirectoryAtPath(root, withIntermediateDirectories = true, attributes = null, error = null)
    return root
}

private val registryLock = NSRecursiveLock()
private val stores = HashMap<String, IosFileKeyValueStore>()

actual fun keyValueStore(name: String, retainCorruptCopy: Boolean): KeyValueStore {
    registryLock.lock()
    try {
        return stores.getOrPut(name) { IosFileKeyValueStore("${keyValueStoreRootPath()}/$name.json", retainCorruptCopy) }
    } finally {
        registryLock.unlock()
    }
}

/**
 * 一个 store = 一个 JSON 文件（字符串到字符串；集合用 `\u0000` 连接，与 jvm 的 Properties 版同一套编码）。
 * 原子写（`atomically = true`）；读不出来就挪成 `.corrupt` 留底（[retainCorruptCopy] 为 false 则直接删），
 * 挪不动时本次不写，宁可不写也不拿空表盖掉原件。
 */
private class IosFileKeyValueStore(
    private val path: String,
    private val retainCorruptCopy: Boolean,
) : KeyValueStore {
    private val lock = NSRecursiveLock()
    private var writable = true
    private var map: Map<String, String> = load()

    private fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    private fun load(): Map<String, String> {
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) return emptyMap()
        try {
            val text = NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)
                ?: error("文件无法按 UTF-8 读取")
            return Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonPrimitive.content }
        } catch (e: Exception) {
            val recovered = runCatching {
                if (retainCorruptCopy) {
                    val corrupt = "$path.corrupt"
                    fm.removeItemAtPath(corrupt, null)
                    check(fm.moveItemAtPath(path, corrupt, null))
                } else {
                    check(fm.removeItemAtPath(path, null))
                }
            }.isSuccess
            if (!recovered) writable = false
            val action = when {
                !recovered -> "本次不写入"
                retainCorruptCopy -> "已另存为 .corrupt"
                else -> "已清除损坏缓存"
            }
            Log.w("KeyValueStore", "$path 读取失败，$action", e)
            return emptyMap()
        }
    }

    /** 写失败抛异常、不发布新快照；只读模式（原件没能留底）维持内存编辑语义。 */
    private fun mutate(block: (MutableMap<String, String>) -> Unit) = locked {
        val next = LinkedHashMap(map)
        block(next)
        if (writable) {
            val text = JsonObject(next.mapValues { JsonPrimitive(it.value) }).toString()
            val ok = NSString.create(string = text).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
            check(ok) { "写入 $path 失败" }
        }
        map = next
    }

    override fun getString(key: String): String? = locked { map[key] }

    override fun putString(key: String, value: String?) = mutate {
        if (value == null) it.remove(key) else it[key] = value
    }

    override fun putStringDurably(key: String, value: String?) = locked {
        check(writable) { "偏好存储不可写" }
        putString(key, value)
    }

    override fun getBoolean(key: String, default: Boolean): Boolean = getString(key)?.toBooleanStrictOrNull() ?: default

    override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())

    override fun getInt(key: String, default: Int): Int = getString(key)?.toIntOrNull() ?: default

    override fun putInt(key: String, value: Int) = putString(key, value.toString())

    override fun getStringSet(key: String): Set<String>? =
        getString(key)?.split('\u0000')?.filter { it.isNotEmpty() }?.toSet()

    override fun putStringSet(key: String, value: Set<String>) = putString(key, value.joinToString("\u0000"))

    override fun remove(key: String) = mutate { it.remove(key) }

    override fun contains(key: String): Boolean = locked { map.containsKey(key) }

    override fun keys(): Set<String> = locked {
        check(retainCorruptCopy || writable) { "无法读取或清除损坏的缓存" }
        map.keys.toSet()
    }

    override fun clear() = mutate { it.clear() }

    override fun replaceAllDurably(entries: Map<String, String>) = locked {
        check(writable) { "偏好存储不可写" }
        mutate { next ->
            next.clear()
            next.putAll(entries)
        }
    }
}
