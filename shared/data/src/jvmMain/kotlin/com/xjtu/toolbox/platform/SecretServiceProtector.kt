package com.xjtu.toolbox.platform

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 主密钥在系统钥匙环里的存取。 */
internal interface MasterKeyring {

    fun lookup(): KeyLookup

    /** 存不进去就抛 [SecretProtectionException]。 */
    fun store(value: String)
}

internal sealed interface KeyLookup {
    data class Found(val value: String) : KeyLookup

    /** 服务正常、钥匙环已解锁，确认没有这一条。只有这一种情况可以新建。 */
    data object Absent : KeyLookup

    /** 没装 libsecret、没有 D-Bus 会话或没有提供者。 */
    data class NoService(val reason: String) : KeyLookup

    /** 锁着、取消解锁、超时或其他错误：密钥可能还在，稍后再试。 */
    data class Unavailable(val reason: String) : KeyLookup
}

/**
 * AES-256-GCM 信封保护，主密钥存系统钥匙环：Linux 是 Secret Service（[id] 为 [ID]），macOS 是钥匙串（见 [KeychainKeyring]）。
 *
 * 主密钥一个进程只取一次，取不到也不再试：会话这时读成了空，中途恢复的话，内存里的空会话会盖掉盘上的旧会话。
 */
internal class SecretServiceProtector(
    private val keyring: MasterKeyring,
    private val root: () -> File,
    private val allowsWrites: () -> Boolean = { StoreWriteGate.allowsWrites },
    /** 比一次查加一次存的超时更长，等得到另一个进程建完。 */
    private val lockWaitNanos: Long = 90_000_000_000L,
    /** 信封里的保护器标识；每个钥匙环各用一个，发版后不能改。 */
    override val id: String = ID,
    /** 建密钥时的进程间锁文件名（放在数据根下）。 */
    private val lockName: String = LOCK_NAME,
    /** 写进日志的钥匙环名字。 */
    private val keyringName: String = "Secret Service",
) : SecretProtector {

    private val random = SecureRandom()

    private val key: SecretKeySpec? by lazy {
        when (val result = obtain()) {
            is KeyLookup.Found -> SecretKeySpec(Base64.getDecoder().decode(result.value), "AES")
            else -> null.also { Log.w(TAG, describe(result)) }
        }
    }

    /** null 表示按明文加 0600 存；盘上已有密文时不能退回明文，交出自己让读写各自失败。 */
    fun orNull(): SecretProtector? = if (key != null || hasEnvelope()) this else null

    override fun protect(plain: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        return nonce + cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(plain)
    }

    override fun unprotect(sealed: ByteArray): ByteArray {
        if (sealed.size < NONCE_BYTES + TAG_BITS / 8) throw SecretProtectionException(SharedDataStrings.current.platformCiphertextBadLength)
        val cipher = cipher(Cipher.DECRYPT_MODE, sealed.copyOf(NONCE_BYTES))
        return try {
            cipher.doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
        } catch (e: GeneralSecurityException) {
            throw SecretProtectionException(SharedDataStrings.current.platformCiphertextTampered, e)
        }
    }

    private fun cipher(mode: Int, nonce: ByteArray): Cipher {
        val secret = key ?: throw SecretProtectionException(SharedDataStrings.current.platformKeyringUnavailableRestart)
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, secret, GCMParameterSpec(TAG_BITS, nonce)) }
    }

    private fun describe(result: KeyLookup): String = when (result) {
        is KeyLookup.NoService -> SharedDataStrings.current.platformKeyringNoService(keyringName, result.reason)
        is KeyLookup.Unavailable -> SharedDataStrings.current.platformKeyringTempUnavailable(keyringName, result.reason)
        else -> SharedDataStrings.current.platformKeyringNoMasterKey
    }

    private fun obtain(): KeyLookup {
        val first = validated(keyring.lookup())
        if (first !is KeyLookup.Absent) return first
        if (!allowsWrites()) return KeyLookup.Unavailable(SharedDataStrings.current.platformKeyringReadonlyNoCreate)
        return try {
            // desktop 与 server 可能同时首启：拿到锁后再查一次，只建一把
            val channel = lockFile()
            try {
                val second = validated(keyring.lookup())
                if (second is KeyLookup.Absent) create(channel) else second
            } finally {
                if (unsettledStore !== channel) channel.close()
            }
        } catch (e: IOException) {
            KeyLookup.Unavailable(SharedDataStrings.current.platformKeyringLockFailed(e.message.orEmpty()))
        }
    }

    /** 没有结果的那次存入可能稍后才生效：锁留到进程退出，不让别的进程先建一把又被它盖掉。 */
    private var unsettledStore: FileChannel? = null

    private fun create(lock: FileChannel): KeyLookup {
        val value = Base64.getEncoder().encodeToString(ByteArray(KEY_BYTES).also(random::nextBytes))
        unsettledStore = lock
        try {
            keyring.store(value)
        } catch (e: SecretProtectionException) {
            return KeyLookup.Unavailable(SharedDataStrings.current.platformKeyringStoreFailed(e.message.orEmpty()))
        }
        unsettledStore = null
        val back = keyring.lookup()
        return if (back == KeyLookup.Found(value)) back else KeyLookup.Unavailable(SharedDataStrings.current.platformKeyringReadbackFailed)
    }

    /** 读到的不是一把合法密钥时不能当作没有，否则会把它换掉。 */
    private fun validated(result: KeyLookup): KeyLookup {
        if (result !is KeyLookup.Found) return result
        val size = runCatching { Base64.getDecoder().decode(result.value).size }.getOrDefault(0)
        return if (size == KEY_BYTES) result else KeyLookup.Unavailable(SharedDataStrings.current.platformKeyringBadKeyFormat)
    }

    /** 拿到锁的通道；关掉它就放锁。 */
    private fun lockFile(): FileChannel {
        val dir = root().toPath()
        Files.createDirectories(dir)
        val channel = FileChannel.open(dir.resolve(lockName), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        try {
            val deadline = System.nanoTime() + lockWaitNanos
            while (true) {
                val lock = try {
                    channel.tryLock()
                } catch (_: OverlappingFileLockException) {
                    null
                }
                if (lock != null) return channel
                if (System.nanoTime() > deadline) throw IOException(SharedDataStrings.current.commonWaitTimeout)
                Thread.sleep(50)
            }
        } catch (_: InterruptedException) {
            channel.close()
            Thread.currentThread().interrupt()
            throw IOException(SharedDataStrings.current.commonWaitInterrupted)
        } catch (e: Exception) {
            channel.close()
            throw e
        }
    }

    /** properties 文件会把值里的冒号转义。 */
    private val envelope = Regex("""xjtu-sealed\\?:1\\?:${Regex.escape(id)}\\?:""")

    private fun hasEnvelope(): Boolean =
        root().listFiles { file -> file.name.endsWith(".properties") }.orEmpty().any { file ->
            runCatching { envelope.containsMatchIn(file.readText(Charsets.ISO_8859_1)) }.getOrDefault(true)
        }

    companion object {
        /** 写在信封里，发版后不能改。 */
        const val ID = "secret-service"

        private const val TAG = "SecureStore"
        private const val KEY_BYTES = 32
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val LOCK_NAME = ".secret-service.lock"
    }
}
