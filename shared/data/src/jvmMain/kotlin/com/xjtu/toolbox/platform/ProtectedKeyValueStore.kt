package com.xjtu.toolbox.platform

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import java.util.Base64

/**
 * 给任意 [KeyValueStore] 套一层凭据保护：写下去的值先交给 [SecretProtector] 保护，读回来的值再解开。
 *
 * 解不开默认抛；[unreadableAsMissing] 时当作没有，给重新登录就能再得到的会话数据用。
 */
internal class ProtectedKeyValueStore(
    private val delegate: KeyValueStore,
    private val protector: SecretProtector?,
    private val protectedKeys: Set<String>? = null,
    private val unreadableAsMissing: Boolean = false,
) : KeyValueStore {

    private fun protects(key: String) = protectedKeys == null || key in protectedKeys

    /** 旧明文只转换一次；多个包装器共用底层存储，迁移与写入不能交错。 */
    internal fun migratePlaintext(key: String) = synchronized(delegate) {
        if (protector == null || !protects(key) || !StoreWriteGate.allowsWrites) return@synchronized
        val stored = delegate.getString(key) ?: return@synchronized
        if (!stored.startsWith(ENVELOPE_PREFIX)) putString(key, stored)
    }

    /** 把现有的旧明文全部转成密文。 */
    internal fun migratePlaintext() = delegate.keys().forEach { migratePlaintext(it) }

    override fun getString(key: String): String? {
        val stored = delegate.getString(key) ?: return null
        if (!protects(key)) return stored
        return try {
            open(stored)
        } catch (e: SecretProtectionException) {
            if (!unreadableAsMissing) throw e
            Log.w("SecureStore", "「$key」解不开，按没有处理", e) // l10n-ignore
            null
        }
    }

    override fun keys(): Set<String> = delegate.keys()

    override fun putString(key: String, value: String?) = synchronized(delegate) {
        delegate.putString(key, encodeForWrite(key, value))
    }

    override fun putStringDurably(key: String, value: String?) = synchronized(delegate) {
        delegate.putStringDurably(key, encodeForWrite(key, value))
    }

    private fun encodeForWrite(key: String, value: String?): String? {
        if (value == null || !protects(key)) return value
        refuseDowngrade(key)
        return seal(value)
    }

    /** 取不到钥匙环里的密钥只是暂时的，不能拿明文盖掉之后还解得开的密文。 */
    private fun refuseDowngrade(key: String) {
        if (protector == null && KEYRING_PREFIXES.any { delegate.getString(key)?.startsWith(it) == true }) {
            throw SecretProtectionException(SharedDataStrings.current.platformKeyringUnavailableNoWrite(key))
        }
    }

    override fun getBoolean(key: String, default: Boolean): Boolean =
        getString(key)?.toBooleanStrictOrNull() ?: default

    override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())

    override fun getInt(key: String, default: Int): Int = getString(key)?.toIntOrNull() ?: default

    override fun putInt(key: String, value: Int) = putString(key, value.toString())

    override fun getStringSet(key: String): Set<String>? = getString(key)?.let { raw ->
        raw.split('\u0000').filter { it.isNotEmpty() }.toSet()
    }

    override fun putStringSet(key: String, value: Set<String>) = putString(key, value.joinToString("\u0000"))

    override fun remove(key: String) = synchronized(delegate) { delegate.remove(key) }

    override fun contains(key: String): Boolean = delegate.contains(key)

    override fun clear() = synchronized(delegate) { delegate.clear() }

    /** 明文 → 盘上的值。没有保护器就原样写，靠文件权限 0600。 */
    private fun seal(value: String): String {
        val local = protector ?: return value
        val sealed = try {
            local.protect(value.encodeToByteArray())
        } catch (e: Exception) {
            throw SecretProtectionException(SharedDataStrings.current.platformProtectorWriteFailed(local.id, e), e)
        }
        return ENVELOPE_PREFIX + local.id + ID_SEPARATOR + Base64.getEncoder().encodeToString(sealed)
    }

    /** 盘上的值 → 明文。明文原样通过；信封要么解开、要么抛。 */
    private fun open(stored: String): String {
        if (!stored.startsWith(ENVELOPE_PREFIX)) return stored
        val rest = stored.removePrefix(ENVELOPE_PREFIX)
        val separator = rest.indexOf(ID_SEPARATOR)
        if (separator <= 0) {
            throw SecretProtectionException(SharedDataStrings.current.platformEnvelopeCorruptedNoId(rest.take(32)))
        }
        val id = rest.substring(0, separator)
        val payload = rest.substring(separator + 1)
        val local = protector
        if (local == null || local.id != id) {
            val mine = if (local == null) SharedDataStrings.current.platformProtectorLocalNone else SharedDataStrings.current.platformProtectorLocalId(local.id)
            throw SecretProtectionException(
                SharedDataStrings.current.platformProtectorMismatch(id, mine),
            )
        }
        val sealed = try {
            Base64.getDecoder().decode(payload)
        } catch (e: IllegalArgumentException) {
            throw SecretProtectionException(SharedDataStrings.current.platformEnvelopeBadBase64(e), e)
        }
        return try {
            local.unprotect(sealed).decodeToString()
        } catch (e: Exception) {
            throw SecretProtectionException(
                SharedDataStrings.current.platformProtectorDecryptFailed(id, e),
                e,
            )
        }
    }

    private companion object {

        /** 信封前缀。**格式版本号写在这里**（`xjtu-sealed:1:` ⇒ 将来换格式就是 `:2:`）。 */
        const val ENVELOPE_PREFIX = "xjtu-sealed:1:"

        /** 前缀之后紧跟保护器 id，用冒号与 base64 载荷分开。 */
        const val ID_SEPARATOR = ':'

        /** 主密钥在系统钥匙环里的两种信封（Linux、macOS）：取不到密钥只是暂时的。 */
        val KEYRING_PREFIXES = listOf(SecretServiceProtector.ID, KeychainKeyring.PROTECTOR_ID).map { ENVELOPE_PREFIX + it + ID_SEPARATOR }
    }
}

/** `:data` 的密文存储 + 凭据保护器 的那一份。 */
fun protectedSecureKeyValueStore(
    name: String,
    legacyFallbackName: String? = null,
    protector: SecretProtector? = secretProtectorForPlatform(),
): KeyValueStore = ProtectedKeyValueStore(secureKeyValueStore(name, legacyFallbackName), protector)
