package com.xjtu.toolbox.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import java.io.File

/**
 * 存密码、cookie、API Key 的 EncryptedSharedPreferences 统一入口。
 *
 * 以前各处自己 try/catch，失败后多数退回 `getSharedPreferences("xxx_fallback")`——那是
 * **明文文件**，注释却写着「仅内存」：Keystore 出问题的机器上，账号密码、CAS TGC、
 * API Key 就明文躺在 shared_prefs 里。现在统一成：
 *
 * 1. 正常创建加密 prefs；失败先等一下再试一次（keystore 服务刚起、正忙时会临时失败）；
 * 2. 还失败、且确认是密钥集损坏（解不开、密钥已作废）才删掉同名文件重建；
 * 3. 其余失败（keystore 临时出错）不删文件，这一次只用进程内内存，下次启动再试——
 *    不能因为一次临时故障就清空账号表；也宁可麻烦也不明文存凭据。
 *
 * 历史遗留的 `legacyFallbackName` 明文文件：能加密时把内容迁进来，然后无论如何都删掉。
 *
 * **按文件名做进程级缓存**：`EncryptedSharedPreferences.create()` 每次都要向 keystore2
 * 取主密钥、解密钥集，是一串跨进程 binder 调用。CredentialStore/AccountStore 在各处被
 * 反复 new，以前每个实例各 create 一次——实测冷启动首帧里主线程因此向 keystore2 发了
 * 146 次 binder、干等约 300ms。实例本身线程安全，全进程共用一份即可；内存兜底模式下
 * 共用也保证了各处读到的是同一份数据。
 */
object SecurePrefs {
    private const val TAG = "SecurePrefs"

    private val opened = java.util.concurrent.ConcurrentHashMap<String, SharedPreferences>()

    fun open(context: Context, name: String, legacyFallbackName: String = "${name}_fallback"): SharedPreferences =
        // computeIfAbsent：并发首次打开同一文件时只 create 一次，后到的线程等它完成
        opened.computeIfAbsent(name) { openUncached(context, name, legacyFallbackName) }

    /**
     * 在后台线程提前打开几个首帧必读的加密文件。
     *
     * 从 `Application.attachBaseContext` 调：之后系统还要装 ContentProvider（WorkManager 等），
     * 这段时间 keystore 的主密钥获取、钥集解密就在后台做完了。主线程稍后 [open] 同名文件时
     * 要么直接命中缓存，要么在 computeIfAbsent 上等这次打开结束——不会重复打开，也不会
     * 比不预热更慢。只是提前，不改变任何加密参数和失败兜底。
     */
    fun prewarm(context: Context, vararg names: String) {
        Thread({
            for (name in names) {
                runCatching { open(context, name) }.onFailure { Log.w(TAG, "prewarm $name failed", it) }
            }
        }, "secure-prefs-prewarm").apply { priority = Thread.NORM_PRIORITY }.start()
    }

    private fun openUncached(context: Context, name: String, legacyFallbackName: String): SharedPreferences {
        // attachBaseContext 阶段 applicationContext 还是 null（LoadedApk 尚未登记 Application），
        // 此时 base ContextImpl 本身就能读写 shared_prefs
        val app = context.applicationContext ?: context
        val secure = openWithRecovery(app, name)

        val legacyFile = File(File(app.applicationInfo.dataDir, "shared_prefs"), "$legacyFallbackName.xml")
        val legacy = if (legacyFile.exists()) {
            app.getSharedPreferences(legacyFallbackName, Context.MODE_PRIVATE).all
        } else emptyMap()

        val target: SharedPreferences = secure ?: run {
            Log.e(TAG, "$name: encryption unavailable, using in-memory prefs (will not persist)")
            InMemorySharedPreferences()
        }
        if (legacy.isNotEmpty()) {
            val editor = target.edit()
            for ((k, v) in legacy) {
                if (target.contains(k)) continue
                @Suppress("UNCHECKED_CAST")
                when (v) {
                    is String -> editor.putString(k, v)
                    is Int -> editor.putInt(k, v)
                    is Long -> editor.putLong(k, v)
                    is Boolean -> editor.putBoolean(k, v)
                    is Float -> editor.putFloat(k, v)
                    is Set<*> -> editor.putStringSet(k, v as Set<String>)
                }
            }
            editor.commit()
        }
        if (legacyFile.exists()) {
            runCatching { app.deleteSharedPreferences(legacyFallbackName) }
            Log.w(TAG, "$name: removed plaintext fallback $legacyFallbackName (${legacy.size} keys)")
        }
        return target
    }

    private fun openWithRecovery(app: Context, name: String): SharedPreferences? {
        runCatching { create(app, name) }.onSuccess { return it }
            .onFailure { Log.w(TAG, "$name: init failed, retrying once", it) }
        Thread.sleep(RETRY_DELAY_MS)
        val second = runCatching { create(app, name) }
        second.getOrNull()?.let { return it }
        val e = second.exceptionOrNull()
        if (e == null || !isCorruptKeyset(e)) {
            Log.e(TAG, "$name: keystore unavailable, keeping the file and using memory this time", e)
            return null
        }
        Log.e(TAG, "$name: keyset corrupt, recreating", e)
        File(app.applicationInfo.dataDir, "shared_prefs")
            .listFiles()?.filter { it.name == "$name.xml" }?.forEach { it.delete() }
        return runCatching { create(app, name) }.getOrNull()
    }

    /**
     * 文件里的密钥集已经解不开（被篡改、主密钥换了、密钥被系统作废）：这种数据救不回来，删了重建才能继续用。
     * keystore 自己出错（[java.security.KeyStoreException]、ProviderException）多半是临时的，不算。
     */
    private fun isCorruptKeyset(e: Throwable): Boolean = generateSequence(e) { it.cause }.any {
        it is javax.crypto.AEADBadTagException ||
            it is android.security.keystore.KeyPermanentlyInvalidatedException ||
            it.javaClass.name.endsWith("InvalidProtocolBufferException") ||
            (it is java.security.GeneralSecurityException && it !is java.security.KeyStoreException)
    }

    private const val RETRY_DELAY_MS = 200L

    private fun create(app: Context, name: String): SharedPreferences = EncryptedSharedPreferences.create(
        name,
        MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
        app,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
}

/** 仅内存、线程安全的 SharedPreferences，加密存储彻底不可用时的兜底。 */
/** Keystore 不可用时的进程内兜底（不落盘）。 */
class InMemorySharedPreferences : SharedPreferences {
    private val map = HashMap<String, Any?>()
    private val listeners = java.util.concurrent.CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()

    @Synchronized override fun getAll(): MutableMap<String, *> = HashMap(map)
    @Synchronized override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    @Synchronized override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    @Synchronized override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
    @Synchronized override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
    @Synchronized override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    @Synchronized override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
    @Synchronized override fun contains(key: String?): Boolean = map.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val puts = HashMap<String, Any?>()
        private val removes = HashSet<String>()
        private var clear = false
        private fun put(key: String?, value: Any?) = apply { if (key != null) { puts[key] = value; removes.remove(key) } }
        override fun putString(key: String?, value: String?) = put(key, value)
        override fun putStringSet(key: String?, values: MutableSet<String>?) = put(key, values?.toSet())
        override fun putLong(key: String?, value: Long) = put(key, value)
        override fun putInt(key: String?, value: Int) = put(key, value)
        override fun putBoolean(key: String?, value: Boolean) = put(key, value)
        override fun putFloat(key: String?, value: Float) = put(key, value)
        override fun remove(key: String?) = apply { if (key != null) { removes += key; puts.remove(key) } }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            val changed: Set<String>
            synchronized(this@InMemorySharedPreferences) {
                if (clear) map.clear()
                removes.forEach { map.remove(it) }
                // 与系统实现一致：put(null) 等同 remove
                puts.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                changed = removes + puts.keys
            }
            changed.forEach { k -> listeners.forEach { it.onSharedPreferenceChanged(this@InMemorySharedPreferences, k) } }
            return true
        }
        override fun apply() { commit() }
    }

    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {
        if (l != null) listeners += l
    }
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {
        if (l != null) listeners -= l
    }
}
