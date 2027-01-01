package com.xjtu.toolbox.data

import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import android.content.Context
import android.util.Log
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.cache.UpgradeCaches
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "DataCache"

/**
 * [RC] 轻量级 JSON 文件缓存（线程安全 + 原子写入）
 * 用于缓存日程、成绩等学期内稳定的数据，二次打开 0ms
 *
 * 缓存目录: `context.cacheDir/data_cache${AccountContext.suffixFor(accountId)}/`
 * 文件名: `{key}.json`
 * 过期策略: 手动失效 + TTL（默认 7 天）
 *
 * 账号隔离：账号在**构造时**定下（默认取当前激活账号），之后不再变。
 * 以前每次 get/put 都现读 [AccountContext.activeAccountId]，一个请求发出去时是账号 A、
 * 回来时已切到账号 B，结果就被写进了 B 的目录（串号）。现在调用方在发请求前建好实例，
 * 写回时自然落在发起时的账号下。长期持有实例的地方（页面 remember、ViewModel）
 * 必须在账号变化时重建实例，否则会一直读写旧账号。
 *
 * 进程内按缓存目录共享同一把锁（包括清理），不同账号目录可以并行。
 * 写入先落同目录临时文件，再原子替换；替换失败时保留旧文件。
 */
class DataCache private constructor(private val cacheDir: File) : ScheduleCacheStore {
    constructor(
        context: Context,
        accountId: String? = AccountContext.activeAccountId,
    ) : this(File(context.applicationContext.cacheDir, "data_cache${AccountContext.suffixFor(accountId)}"))

    private val lock = directoryLock(cacheDir)

    /**
     * 供后台预载和首屏同步读取共用的文件快照。磁盘写回后用 [publish] 更新内存。
     * [decode] 在并发首次读取时可能执行两次，只做纯解码，不执行写入等副作用。
     */
    internal class Snapshot<T>(private val key: String, private val ttlMs: Long, private val decode: (String?) -> T) {
        private class Entry<T>(val account: String?, val decoded: Lazy<T>)

        private val held = AtomicReference<Entry<T>?>()

        fun read(context: Context, account: String?): T {
            val observed = held.get()
            val entry = observed?.takeIf { it.account == account } ?: run {
                val cache = DataCache(context, account)
                synchronized(cache.lock) {
                    // 等目录锁时预载可能已读完。原文随读取一起发布，防止首屏再读一遍。
                    held.get()?.takeIf { it.account == account } ?: run {
                        val raw = cache.get(key, ttlMs)
                        // 写盘失败也会发布内存值。旧读取不能盖掉它或另一个账号的新快照。
                        Entry(account, lazy(LazyThreadSafetyMode.PUBLICATION) { decode(raw) }).also {
                            held.compareAndSet(observed, it)
                        }
                    }
                }
            }
            // 解码不占目录锁，也不等另一线程解码。期间若同一账号已刷新，首屏直接用新值。
            val value = entry.decoded.value
            val updated = held.get()?.takeIf { it !== entry && it.account == account }
            return if (updated == null) value else updated.decoded.value
        }

        fun publish(account: String?, value: T) {
            held.set(Entry(account, lazyOf(value)))
        }
    }

    /** ── [ScheduleCacheStore] 的五个一行转发 ── */
    override fun readJson(key: String, ttlMs: Long): String? = get(key, ttlMs)

    override fun writeJson(key: String, json: String) { put(key, json) }

    override fun readJsonStale(key: String): String? = getStale(key)

    override fun dropJson(key: String) { invalidate(key) }

    override fun ageMsOfJson(key: String): Long? = ageMs(key)
    companion object {
        /** 默认 TTL: 7 天（日程/成绩在学期内基本稳定） */
        const val DEFAULT_TTL_MS = 7L * 24 * 60 * 60 * 1000L

        // 不移除锁：已有 DataCache 实例可能仍持有它。
        private val directoryLocks = ConcurrentHashMap<String, Any>()

        internal fun directoryLock(dir: File): Any =
            directoryLocks.computeIfAbsent(dir.canonicalPath) { Any() }

        /** 删除账号缓存时与所有 DataCache 实例使用同一把锁。 */
        internal fun deleteDirectory(dir: File): Boolean =
            synchronized(directoryLock(dir)) { dir.deleteRecursively() }

        private val UNSAFE_FILE_CHARS = Regex("[^a-zA-Z0-9_-]")

        /**
         * 安装包变了（升级、同版本号重新发包后覆盖安装）就把全部账号的 `data_cache*` 目录清空，规则见 [UpgradeCaches]。
         * 必须在任何读缓存之前调用，放在 [com.xjtu.toolbox.XjtuApp.attachBaseContext]：
         * 它早于所有 ContentProvider（含 WorkManager 的自动初始化）执行，升级后重新调度的
         * Worker 不可能抢在清理之前跑起来；放 onCreate 则有这个窗口。
         *
         * 判据用 versionCode + lastUpdateTime 而不是只看 versionCode：同一个版本号重新打包
         * 发布（4.9.4、4.9.5 都发生过）时 mapping 也可能变，只有安装时间能区分。
         *
         * [migrate] 从旧缓存里算出一份独立的数据留到新版，见 [com.xjtu.toolbox.notification.DndUpgradeSchedule]。
         */
        fun clearIfPackageChanged(
            context: Context,
            migrate: ((ScheduleCacheStore) -> Pair<String, String>?)? = null,
        ) {
            // attachBaseContext 阶段 applicationContext 还是 null，直接用传进来的 base context
            val app = context.applicationContext ?: context
            val installedAt = runCatching {
                app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            }.getOrDefault(0L)
            // 这时平台的键值存储还没初始化，直接用 SharedPreferences
            val meta = app.getSharedPreferences(UpgradeCaches.META_STORE, Context.MODE_PRIVATE)
            UpgradeCaches.sweep(
                build = "${com.xjtu.toolbox.BuildConfig.VERSION_CODE}@$installedAt",
                saved = meta.getString(UpgradeCaches.KEY_BUILD, null),
                record = { meta.edit().putString(UpgradeCaches.KEY_BUILD, it).apply() },
            ) { clearAllAccounts(app, migrate) }
        }

        /** 全部清干净才返回 true。 */
        private fun clearAllAccounts(app: Context, migrate: ((ScheduleCacheStore) -> Pair<String, String>?)?): Boolean {
            // 包已经换了，下载的安装包没用了（一个 35MB，以前一直留着）
            runCatching { File(app.cacheDir, "updates").deleteRecursively() }
            // listFiles 返回 null 表示 cacheDir 本身读不了（I/O 错误），不能当"没有目录"处理
            val dirs = app.cacheDir.listFiles { f -> f.isDirectory && f.name.startsWith("data_cache") } ?: return false
            // deleteRecursively 失败只返回 false、不一定抛异常，必须看返回值
            return dirs.all { dir ->
                runCatching {
                    synchronized(directoryLock(dir)) {
                        // 只允许用当前模型重新生成独立的数据，绝不把原缓存文件带入新版。
                        val cache = DataCache(dir)
                        val entry = runCatching { migrate?.invoke(cache) }.getOrNull()
                        deleteDirectory(dir).also { cleared ->
                            if (cleared && entry != null) cache.put(entry.first, entry.second)
                        }
                    }
                }
                    .onFailure { Log.w(TAG, "clear ${dir.name} failed", it) }
                    .getOrDefault(false)
            }
        }
    }

    /**
     * 读取缓存
     * @param key 缓存键（如 "schedule_2024-2025-2"）
     * @param ttlMs 最大有效期（毫秒），超时返回 null
     * @return JSON 字符串，或 null（未缓存/已过期）
     */
    fun get(key: String, ttlMs: Long = DEFAULT_TTL_MS): String? {
        synchronized(lock) {
            val file = File(cacheDir, "${key.sanitize()}.json")
            if (!file.exists()) return null
            val age = System.currentTimeMillis() - file.lastModified()
            if (age > ttlMs) {
                Log.d(TAG, "get($key): expired (age=${age / 1000}s > ttl=${ttlMs / 1000}s)")
                // 不删：断网时的兜底（[getStale]）还要读它，下次取到新的自然盖掉
                return null
            }
            return try {
                file.readText().also {
                    Log.d(TAG, "get($key): hit (age=${age / 1000}s, size=${it.length})")
                }
            } catch (e: Exception) {
                Log.w(TAG, "get($key): read error", e)
                null
            }
        }
    }

    /**
     * 写入缓存（原子写入：先写 .tmp 再 rename）
     * @param key 缓存键
     * @param json JSON 字符串
     */
    fun put(key: String, json: String): Boolean {
        return synchronized(lock) {
            try {
                cacheDir.mkdirs()
                val file = File(cacheDir, "${key.sanitize()}.json")
                val tmpFile = File.createTempFile("cache-", ".tmp", cacheDir)
                try {
                    tmpFile.writeText(json)
                    // 不支持原子替换或替换失败时，保留旧文件，不直接覆盖。
                    Files.move(tmpFile.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    tmpFile.delete()
                }
                Log.d(TAG, "put($key): written ${json.length} bytes")
                true
            } catch (e: Exception) {
                Log.w(TAG, "put($key): write error", e)
                false
            }
        }
    }

    /**
     * 返回指定 key 缓存的年龄（毫秒），即「距上次写入过去了多久」。
     * 未缓存返回 null。不受 TTL 限制——即使已过 TTL，只要文件还在就返回真实年龄，
     * 供调用方（如 Agent）在联网失败回退缓存时如实告知数据新鲜度。
     */
    /** 按类型读缓存；过期、不存在或读不回来（旧格式损坏）都返回 null，调用方重新拉。 */
    inline fun <reified T> read(key: String, ttlMs: Long = DEFAULT_TTL_MS): T? =
        get(key, ttlMs)?.let { runCatching { AppJson.decodeFromString<T>(it) }.getOrNull() }

    /** 不看过期时间，网络失败时兜底用。 */
    inline fun <reified T> readStale(key: String): T? =
        getStale(key)?.let { runCatching { AppJson.decodeFromString<T>(it) }.getOrNull() }

    inline fun <reified T> write(key: String, value: T) = put(key, AppJson.encodeToString(value))

    fun ageMs(key: String): Long? {
        synchronized(lock) {
            val file = File(cacheDir, "${key.sanitize()}.json")
            if (!file.exists()) return null
            return System.currentTimeMillis() - file.lastModified()
        }
    }

    /** 读取缓存内容，忽略 TTL（只要文件存在就返回）。用于联网失败时的兜底回退。 */
    fun getStale(key: String): String? {
        synchronized(lock) {
            val file = File(cacheDir, "${key.sanitize()}.json")
            if (!file.exists()) return null
            return try {
                file.readText()
            } catch (e: Exception) {
                Log.w(TAG, "getStale($key): read error", e)
                null
            }
        }
    }

    /**
     * 使指定缓存失效
     */
    fun invalidate(key: String): Boolean = synchronized(lock) {
        val file = File(cacheDir, "${key.sanitize()}.json")
        if (Files.notExists(file.toPath())) return@synchronized true
        file.delete().also { deleted ->
            if (deleted) Log.d(TAG, "invalidate($key)")
            else Log.w(TAG, "invalidate($key): delete failed")
        }
    }

    /**
     * 清除所有缓存
     */
    fun clearAll() {
        synchronized(lock) {
            cacheDir.listFiles()?.forEach { it.delete() }
            Log.d(TAG, "clearAll()")
        }
    }

    /** 安全化文件名 */
    private fun String.sanitize(): String = replace(UNSAFE_FILE_CHARS, "_")
}
