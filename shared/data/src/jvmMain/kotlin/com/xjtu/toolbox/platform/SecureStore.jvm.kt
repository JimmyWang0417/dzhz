package com.xjtu.toolbox.platform

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.auth.CasGate
import java.io.File

/** 桌面端的安全存储落点。 */
@Volatile
var dataRootOverride: File? = null

/** 本端数据根目录。 */
internal fun dataRoot(): File =
    dataRootOverride ?: JvmAppDirs.dataRoot()

/** 数据根目录的对外形态：宿主拿它下面的子目录。 */
fun dataRootDir(): File = dataRoot()

// 桌面没有 Android 旧明文文件迁移步骤，legacyFallbackName 不使用。
actual fun secureKeyValueStore(name: String, legacyFallbackName: String?): KeyValueStore {
    val raw = jvmFileKeyValueStore(File(dataRoot(), "$name.properties"))
    val store = when {
        name == AccountStore.FILE_NAME -> ProtectedKeyValueStore(raw, secretProtectorForPlatform(), setOf("accounts"))
        isSessionStore(name) -> ProtectedKeyValueStore(raw, secretProtectorForPlatform(), unreadableAsMissing = true)
        else -> return raw
    }
    // 加密失败时保留明文，下次打开再试；不因此打不开存储
    runCatching { store.migratePlaintext() }
        .onFailure { Log.w("SecureStore", "$name 明文转密文失败", it) } // l10n-ignore
    return store
}

private val sessionStores = setOf("xjtu_cookies", "github_community", "serve", "serve_schedule", "webdav_credentials", CasGate.STORE_NAME)
private val sessionStorePrefixes = listOf("cookies_", "sites_", "plugin_sec_")

/** 存会话与同步凭据的存储：cookie、站点快照、GitHub 登录态、serve 访问令牌与 Web 日程密钥、WebDAV 凭据、登录闸门的标记。其余是缓存与设置，不加密。 */
internal fun isSessionStore(name: String): Boolean =
    name in sessionStores || sessionStorePrefixes.any(name::startsWith)

actual fun wipeSecureStore(name: String) =
    wipeJvmFileKeyValueStore(File(dataRoot(), "$name.properties"))

actual fun elapsedRealtimeMs(): Long = System.nanoTime() / 1_000_000

actual fun deviceBootId(): String? = bootId

/** Linux 和 macOS 由内核给出；Windows 没有公开的对应接口。 */
private val bootId: String? by lazy {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    runCatching {
        when {
            "linux" in os -> File("/proc/sys/kernel/random/boot_id").readText()
            "mac" in os -> ProcessBuilder("/usr/sbin/sysctl", "-n", "kern.bootsessionuuid").start().inputStream.bufferedReader().use { it.readText() }
            else -> null
        }
    }.getOrNull()?.trim()?.ifEmpty { null }
}

/** 桌面：用操作系统名 + 架构 + 当前用户拼一个「同机同值」的稳定种子。 */
actual fun stableDeviceFingerprintFields(): List<String> = listOf(
    "desktop",
    System.getProperty("os.name") ?: "",
    System.getProperty("os.version") ?: "",
    System.getProperty("os.arch") ?: "",
    System.getProperty("user.name") ?: "",
)
