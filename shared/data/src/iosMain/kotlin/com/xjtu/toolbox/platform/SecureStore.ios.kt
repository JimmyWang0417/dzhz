@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.platform

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.auth.casSha256
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.Foundation.NSFileManager
import platform.Foundation.NSRecursiveLock
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecDuplicateItem
import platform.Security.errSecItemNotFound
import platform.Security.errSecMissingEntitlement
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.darwin.sysctlbyname
import platform.posix.CLOCK_MONOTONIC_RAW
import platform.posix.clock_gettime_nsec_np
import platform.posix.size_tVar

private const val SERVICE = "com.xjtu.toolbox.secure"
private const val INSTALL_MARKER = "secure_install"

private val registryLock = NSRecursiveLock()
private val stores = HashMap<String, KeychainStore>()
private var installChecked = false

/**
 * 每个具名存储是钥匙串里的一条记录，内容是整张表。条目名取散列，学号不会出现在钥匙串的索引里。
 * 只在本机可用、不进备份；手机重启后要解锁过一次才读得到，后台检查要用，所以不收得更紧。
 */
actual fun secureKeyValueStore(name: String, legacyFallbackName: String?): KeyValueStore {
    registryLock.lock()
    try {
        dropLeftoversOfPreviousInstall()
        return stores.getOrPut(name) { KeychainStore(itemName(name)) }
    } finally {
        registryLock.unlock()
    }
}

actual fun wipeSecureStore(name: String) = secureKeyValueStore(name, null).clear()

private fun itemName(name: String): String =
    casSha256(name.encodeToByteArray()).joinToString("") { it.toUByte().toString(16).padStart(2, '0') }

/** 卸载 App 时系统不清钥匙串。重新安装后先清掉上次留下的，免得别人装回来直接进了旧账号。 */
private fun dropLeftoversOfPreviousInstall() {
    if (installChecked) return
    // 看文件在不在，不看内容：手机重启后还没解锁时文件读不出来，按内容判断会把账号误清掉
    if (!NSFileManager.defaultManager.fileExistsAtPath("${keyValueStoreRootPath()}/$INSTALL_MARKER.json")) {
        val status = withCfString(SERVICE) { service ->
            useCfDictionary(kSecClass to kSecClassGenericPassword, kSecAttrService to service) { SecItemDelete(it) }
        }
        // 手机重启后还没解锁时删不动，下次再试
        if (status != errSecSuccess && status != errSecItemNotFound && status != errSecMissingEntitlement) return
        keyValueStore(INSTALL_MARKER).putBoolean("seen", true)
    }
    installChecked = true
}

private inline fun <R> withCfString(text: String, block: (CFStringRef) -> R): R {
    val value = checkNotNull(CFStringCreateWithCString(null, text, kCFStringEncodingUTF8)) { SharedDataStrings.current.commonOutOfMemory }
    try {
        return block(value)
    } finally {
        CFRelease(value)
    }
}

/**
 * 读写都整张表进出。[SecureStoreUnavailable] 表示暂时读不到，不能当成空表，否则会把账号覆盖掉。
 *
 * 没有钥匙串权限的环境（没签名的安装包、部分在别的系统上跑 iOS 应用的工具）只在内存里存，
 * 退出应用就没了，绝不改写到普通文件里。
 */
private class KeychainStore(private val item: String) : KeyValueStore {
    private val lock = NSRecursiveLock()
    private var cached: Map<String, String>? = null
    private var memoryOnly = false

    private fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    private fun current(): Map<String, String> = cached ?: read().also { cached = it }

    private fun read(): Map<String, String> = memScoped {
        val result = alloc<CFTypeRefVar>()
        val status = query(
            kSecReturnData to kCFBooleanTrue,
            kSecMatchLimit to kSecMatchLimitOne,
        ) { SecItemCopyMatching(it, result.ptr) }
        when (status) {
            errSecSuccess -> {
                val data: CFDataRef = checkNotNull(result.value).reinterpret()
                decode(data.toByteArrayAndRelease())
            }
            errSecItemNotFound -> emptyMap()
            errSecMissingEntitlement -> {
                fallBackToMemory()
                emptyMap()
            }
            else -> throw SecureStoreUnavailable("read", status)
        }
    }

    private fun decode(bytes: ByteArray): Map<String, String> = try {
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject.mapValues { it.value.jsonPrimitive.content }
    } catch (_: Exception) {
        throw SecureStoreUnavailable("decode", -1)
    }

    private fun fallBackToMemory() {
        if (!memoryOnly) Log.w("SecureStore", "当前环境没有钥匙串，登录状态只保留到退出应用") // l10n-ignore
        memoryOnly = true
    }

    private fun write(next: Map<String, String>) {
        if (!memoryOnly) {
            val status = if (next.isEmpty()) delete() else save(encode(next))
            if (status == errSecMissingEntitlement) fallBackToMemory()
            else if (status != errSecSuccess) throw SecureStoreUnavailable("write", status)
        }
        cached = next
    }

    private fun encode(map: Map<String, String>): ByteArray =
        JsonObject(map.mapValues { JsonPrimitive(it.value) }).toString().encodeToByteArray()

    private fun save(bytes: ByteArray): Int = useCfData(bytes) { data ->
        val updated = query { match -> useCfDictionary(kSecValueData to data) { SecItemUpdate(match, it) } }
        if (updated != errSecItemNotFound) return@useCfData updated
        val added = query(
            kSecValueData to data,
            kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ) { SecItemAdd(it, null) }
        if (added != errSecDuplicateItem) added
        else query { match -> useCfDictionary(kSecValueData to data) { SecItemUpdate(match, it) } }
    }

    private fun delete(): Int = query { SecItemDelete(it) }.let { if (it == errSecItemNotFound) errSecSuccess else it }

    private inline fun query(
        vararg extra: Pair<CFStringRef?, CFTypeRef?>,
        block: (platform.CoreFoundation.CFMutableDictionaryRef) -> Int,
    ): Int = withCfString(SERVICE) { service ->
        withCfString(item) { account ->
            useCfDictionary(
                kSecClass to kSecClassGenericPassword,
                kSecAttrService to service,
                kSecAttrAccount to account,
                *extra,
                block = block,
            )
        }
    }

    private fun mutate(change: (MutableMap<String, String>) -> Unit) = locked {
        val next = LinkedHashMap(current())
        change(next)
        write(next)
    }

    override fun getString(key: String): String? = locked { current()[key] }

    override fun putString(key: String, value: String?) = mutate {
        if (value == null) it.remove(key) else it[key] = value
    }

    override fun getBoolean(key: String, default: Boolean): Boolean = getString(key)?.toBooleanStrictOrNull() ?: default

    override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())

    override fun getInt(key: String, default: Int): Int = getString(key)?.toIntOrNull() ?: default

    override fun putInt(key: String, value: Int) = putString(key, value.toString())

    override fun getStringSet(key: String): Set<String>? =
        getString(key)?.split('\u0000')?.filter { it.isNotEmpty() }?.toSet()

    override fun putStringSet(key: String, value: Set<String>) = putString(key, value.joinToString("\u0000"))

    override fun remove(key: String) = mutate { it.remove(key) }

    override fun contains(key: String): Boolean = locked { key in current() }

    override fun keys(): Set<String> = locked { current().keys.toSet() }

    /** 不先读：内容坏了或读不出来时也要能清掉。 */
    override fun clear() = locked { write(emptyMap()) }
}

/** iOS 单调时钟（毫秒）。`systemUptime` 在手机休眠时会停，会话有效期会被算长，所以取休眠时照走的那一个。 */
actual fun elapsedRealtimeMs(): Long =
    (clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW.toUInt()) / 1_000_000uL).toLong()

actual fun deviceBootId(): String? = memScoped {
    val size = alloc<size_tVar>()
    size.value = BOOT_ID_BYTES.convert()
    val text = allocArray<ByteVar>(BOOT_ID_BYTES)
    if (sysctlbyname("kern.bootsessionuuid", text, size.ptr, null, 0.convert()) != 0) null
    else text.toKString().takeIf { it.isNotBlank() }
}

/** UUID 36 个字符加结尾的 0，留了余量。 */
private const val BOOT_ID_BYTES = 64

/** iOS 设备指纹兜底种子字段。 */
actual fun stableDeviceFingerprintFields(): List<String> = listOf("iOS")
