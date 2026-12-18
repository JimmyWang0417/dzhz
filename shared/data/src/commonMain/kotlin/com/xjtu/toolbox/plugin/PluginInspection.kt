package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.util.toHex
import kotlin.io.encoding.Base64
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

class InspectedPackage internal constructor(
    val manifest: PluginPackageManifest,
    val runtime: PluginManifest,
    val signerSha256: String,
    val files: Map<String, PluginFileEntry>,
)

/** Delivers a chunk at a time. Buffers are only valid for the duration of the callback. */
fun interface PluginEntryReader {
    fun read(name: String, consume: (ByteArray, Int) -> Unit)
}

private fun PluginEntryReader.bytes(name: String): ByteArray {
    val data = Buffer()
    read(name) { chunk, count ->
        require(count in 1..chunk.size && data.size + count <= MAX_PACKAGE_BYTES) { "插件包解压后超过 32 MB" }
        data.write(chunk, 0, count)
    }
    return data.readByteArray()
}

private fun decodePluginBase64(value: String, field: String): ByteArray = try {
    Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(value.trim()).also { require(it.isNotEmpty()) }
} catch (_: IllegalArgumentException) {
    throw IllegalArgumentException("$field 不是合法的 Base64")
}

fun inspectPluginPackage(names: List<String>, supportedApi: Int, reader: PluginEntryReader): InspectedPackage {
    require(names.isNotEmpty()) { "插件包是空的" }
    validatePluginEntries(names)
    val bytes = reader.bytes(PACKAGE_MANIFEST_NAME)
    val manifest = parsePackageManifest(bytes)
    validatePackageManifest(manifest, supportedApi)
    val key = decodePluginBase64(manifest.pubkey, "pubkey")
    val signature = decodePluginBase64(
        reader.bytes(PACKAGE_SIGNATURE_NAME).decodeToString().filterNot(Char::isWhitespace), PACKAGE_SIGNATURE_NAME,
    )
    require(verifyPluginEcdsa(key, bytes, signature)) { "签名校验失败：清单被改过，或者不是这把公钥签的" }
    var remaining = MAX_PACKAGE_BYTES
    for (file in manifest.files) {
        require(file.path in names) { "插件包缺少 ${file.path}" }
        require(file.size in 0..remaining) { "插件包解压后超过 32 MB" }
        remaining -= file.size
    }
    for (file in manifest.files) verifyPluginEntry(reader, file)
    return InspectedPackage(manifest, manifest.toRuntimeManifest(), casSha256(key).toHex(), manifest.files.associateBy { it.path })
}

/** Repeat on extraction. The caller discards the temporary output on any failure. */
fun verifyPluginEntry(reader: PluginEntryReader, file: PluginFileEntry, write: ((ByteArray, Int) -> Unit)? = null) {
    require(isSafePluginPath(file.path) && file.size in 0..MAX_PACKAGE_BYTES)
    var size = 0L
    val hash = pluginStreamSha256 { update ->
        reader.read(file.path) { bytes, count ->
            require(count in 1..bytes.size && count <= file.size - size) { "${file.path} 大小不符" }
            size += count
            update(bytes, count)
            write?.invoke(bytes, count)
        }
    }
    require(size == file.size) { "${file.path} 大小不符（清单写 ${file.size}，实际 $size）" }
    require(hash.toHex() == file.sha256) { "${file.path} 的 sha256 不符，包内容被改过" }
}
