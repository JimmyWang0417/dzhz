@file:OptIn(
    kotlin.experimental.ExperimentalNativeApi::class,
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlinx.coroutines.InternalCoroutinesApi::class,
)

package com.xjtu.toolbox.platform

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.cstr
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.internal.SynchronizedObject
import kotlinx.coroutines.internal.synchronized
import kotlinx.coroutines.withContext

private const val MAX_RAW_FILE_BYTES = 4 * 1024 * 1024
private val safeAssetName = Regex("^[a-z0-9][a-z0-9._-]*$")
private val rawFileLock = SynchronizedObject()
private var rawFileReader: CPointer<CFunction<(CPointer<ByteVar>?, CPointer<ByteVar>?, Int) -> Int>>? = null

@CName("DzhzSetRawFileReader")
fun setRawFileReader(reader: CPointer<CFunction<(CPointer<ByteVar>?, CPointer<ByteVar>?, Int) -> Int>>?) {
    synchronized(rawFileLock) {
        rawFileReader = reader
    }
}

internal fun readRawFileText(dir: String, name: String): String {
    require(safeAssetName.matches(name) && ".." !in name) { "无效的资源文件名: $name" }
    val reader = synchronized(rawFileLock) { rawFileReader }
        ?: error("安装包资源读取器未初始化")
    val path = "$dir/$name"
    val bytes = memScoped {
        val cPath = path.cstr.ptr
        val size = reader(cPath, null, 0)
        check(size in 0..MAX_RAW_FILE_BYTES) { "安装包里没有 $path" }
        if (size == 0) return@memScoped ByteArray(0)
        ByteArray(size).also { buffer ->
            val copied = buffer.usePinned { pinned ->
                reader(cPath, pinned.addressOf(0), size)
            }
            check(copied == size) { "读取安装包资源失败: $path" }
        }
    }
    return bytes.decodeToString(throwOnInvalidSequence = true)
}

/** 从鸿蒙 HAP 的 `rawfile/content/` 读随包文本。 */
actual suspend fun readBundledText(name: String): String = withContext(Dispatchers.IO) {
    readRawFileText(BUNDLED_CONTENT_DIR, name)
}
