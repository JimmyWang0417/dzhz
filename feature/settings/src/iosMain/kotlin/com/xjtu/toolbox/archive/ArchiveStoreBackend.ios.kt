@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.archive

import com.xjtu.toolbox.platform.keyValueStoreRootPath
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile

/** iOS 侧的 store 投影（只读）：读 `keyValueStore` 在 Application Support 下落的 `<name>.json`。 */
actual fun archiveDataRoot(): String? = keyValueStoreRootPath()

actual fun archiveStoreBackend(): ArchiveStoreBackend = IosStoreBackend(keyValueStoreRootPath())

private class IosStoreBackend(private val root: String) : ArchiveStoreBackend {

    override fun storeNames(): List<String> =
        (NSFileManager.defaultManager.contentsOfDirectoryAtPath(root, null) ?: emptyList<Any?>())
            .filterIsInstance<String>()
            .filter { it.endsWith(".json") }
            .map { it.removeSuffix(".json") }
            .sorted()

    override fun readStore(rawName: String): StoreSnapshot? {
        if (!ArchivePaths.isSafeSegment(rawName)) return null
        val text = NSString.stringWithContentsOfFile("$root/$rawName.json", NSUTF8StringEncoding, null) ?: return null
        val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val keys = linkedMapOf<String, StoreValue>()
        obj.forEach { (k, v) -> keys[k] = inferValue(v.jsonPrimitive.content) }
        return ArchiveCodec.normalizeWrittenAt(rawName, keys)
    }
}

/** 与桌面同一套反推：落盘只有字符串，带标签的值靠内容猜；集合用 `\u0000` 分隔。 */
private fun inferValue(raw: String): StoreValue {
    if (raw.contains('\u0000')) {
        return StoreValue.SetValue(raw.split('\u0000').filter { it.isNotEmpty() })
    }
    raw.toBooleanStrictOrNull()?.let { return StoreValue.B(it) }
    raw.toIntOrNull()?.let { return StoreValue.I(it) }
    raw.toLongOrNull()?.let { return StoreValue.L(it) }
    raw.toFloatOrNull()?.let { return StoreValue.F(it) }
    return StoreValue.S(raw)
}
