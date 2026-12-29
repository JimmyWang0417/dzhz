@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.platform

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Security.SecKeyCreateWithData
import platform.Security.SecKeyRef
import platform.Security.kSecAttrKeyClass
import platform.Security.kSecAttrKeyClassPublic
import platform.Security.kSecAttrKeyType

/** 建一份 CFData 用完即放。空内容也合法。 */
internal inline fun <R> useCfData(bytes: ByteArray, block: (CFDataRef) -> R): R {
    val source = if (bytes.isEmpty()) ByteArray(1) else bytes
    val data = checkNotNull(
        source.usePinned { CFDataCreate(null, it.addressOf(0).reinterpret(), bytes.size.convert()) },
    ) { SharedDataStrings.current.commonOutOfMemory }
    try {
        return block(data)
    } finally {
        CFRelease(data)
    }
}

/** 拷出内容并释放这份 CFData（系统函数名里带 Create / Copy 的返回值归调用方）。 */
internal fun CFDataRef.toByteArrayAndRelease(): ByteArray = try {
    val size = CFDataGetLength(this).toInt()
    if (size == 0) ByteArray(0) else checkNotNull(CFDataGetBytePtr(this)).readBytes(size)
} finally {
    CFRelease(this)
}

/** 建一份 CFDictionary 用完即放。值由字典自己留一份引用。 */
internal inline fun <R> useCfDictionary(vararg entries: Pair<CFStringRef?, CFTypeRef?>, block: (CFMutableDictionaryRef) -> R): R {
    val dictionary = checkNotNull(
        CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr),
    ) { SharedDataStrings.current.commonOutOfMemory }
    try {
        entries.forEach { (key, value) -> CFDictionaryAddValue(dictionary, key, value) }
        return block(dictionary)
    } finally {
        CFRelease(dictionary)
    }
}

/** 由公钥原始字节建系统的钥匙对象；格式不对返回 null。用完要 [CFRelease]。 */
internal fun publicSecKey(bytes: ByteArray, type: CFStringRef?): SecKeyRef? = useCfData(bytes) { data ->
    useCfDictionary(kSecAttrKeyType to type, kSecAttrKeyClass to kSecAttrKeyClassPublic) { attributes ->
        SecKeyCreateWithData(data, attributes, null)
    }
}

/** 读一段 DER：[start] 处必须是 [tag]，返回内容所在的下标范围，越界直接抛。 */
internal fun derBody(bytes: ByteArray, start: Int, tag: Int): IntRange {
    require(bytes[start].toInt() and 0xff == tag)
    val first = bytes[start + 1].toInt() and 0xff
    val header: Int
    val length: Int
    if (first < 0x80) {
        header = 2
        length = first
    } else {
        val count = first and 0x7f
        require(count in 1..3)
        header = 2 + count
        length = (0 until count).fold(0) { value, index -> (value shl 8) or (bytes[start + 2 + index].toInt() and 0xff) }
    }
    val from = start + header
    require(length > 0 && from + length <= bytes.size)
    return from until from + length
}
