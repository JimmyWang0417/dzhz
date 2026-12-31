package com.xjtu.toolbox.platform

import android.content.Context
import android.content.SharedPreferences

/** `Application.onCreate` 里调一次，把进程级 `Context` 交给 `:core`。 */
fun initAndroidPlatform(context: Context) {
    appContext = context.applicationContext
}

private var appContext: Context? = null

/** 各 Android actual 共用的句柄。未初始化时返回 null，让调用方自己决定静默还是报错。 */
fun androidPlatformContext(): Context? = appContext

private fun requireContext(): Context = appContext
    ?: error("initAndroidPlatform(context) 还没被调用 —— 见 :core 的 platform/KeyValueStore.kt")

/** 仅 Android 宿主安装。测试及未安装的宿主沿用原来的偏好存储。 */
@Volatile
var androidPreferenceProvider: ((Context, String) -> SharedPreferences)? = null

private class AndroidKeyValueStore(private val name: String) : KeyValueStore {
    private val prefs: SharedPreferences
        get() = androidPreferenceProvider?.invoke(requireContext(), name)
            ?: requireContext().getSharedPreferences(name, Context.MODE_PRIVATE)

    // 迁移前有些键是 putInt/putLong 存的，按字符串读会抛 ClassCastException，转成文本交回去
    override fun getString(key: String): String? =
        try { prefs.getString(key, null) } catch (_: ClassCastException) { prefs.all[key]?.toString() }
    override fun putString(key: String, value: String?) {
        val context = requireContext()
        val preferences = prefs
        AndroidWrittenAtStore.withLock {
            // 与 SharedPreferences 语义一致：写 null 等于删键
            if (value == null) {
                preferences.edit().remove(key).apply()
                AndroidWrittenAtStore.removeIfSeparate(context, name, preferences, key)
            } else {
                preferences.edit().putString(key, value).apply()
                AndroidWrittenAtStore.recordIfSeparate(context, name, preferences, key)
            }
        }
    }

    override fun putStringDurably(key: String, value: String?) {
        val context = requireContext()
        val preferences = prefs
        AndroidWrittenAtStore.withLock {
            val previous = try {
                preferences.getString(key, null)
            } catch (_: ClassCastException) {
                preferences.all[key]?.toString()
            }
            if (!preferences.edit().putString(key, value).commit()) {
                // commit 先改进程内的值。即使回写磁盘也失败，下一轮仍应读到旧值。
                preferences.edit().putString(key, previous).commit()
                error("偏好存储写入失败")
            }
            if (value == null) {
                AndroidWrittenAtStore.removeIfSeparate(context, name, preferences, key)
            } else {
                AndroidWrittenAtStore.recordIfSeparate(context, name, preferences, key)
            }
        }
    }

    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    override fun putBoolean(key: String, value: Boolean) {
        val context = requireContext()
        val preferences = prefs
        AndroidWrittenAtStore.withLock {
            preferences.edit().putBoolean(key, value).apply()
            AndroidWrittenAtStore.recordIfSeparate(context, name, preferences, key)
        }
    }

    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)
    override fun putInt(key: String, value: Int) {
        val context = requireContext()
        val preferences = prefs
        AndroidWrittenAtStore.withLock {
            preferences.edit().putInt(key, value).apply()
            AndroidWrittenAtStore.recordIfSeparate(context, name, preferences, key)
        }
    }

    // 从桌面导入的存档里这两种是文本，按原类型读不出来就转一次
    override fun getLong(key: String, default: Long): Long =
        try { prefs.getLong(key, default) } catch (_: ClassCastException) { super.getLong(key, default) }
    override fun putLong(key: String, value: Long) {
        val context = requireContext()
        val preferences = prefs
        AndroidWrittenAtStore.withLock {
            preferences.edit().putLong(key, value).apply()
            AndroidWrittenAtStore.recordIfSeparate(context, name, preferences, key)
        }
    }

    override fun getFloat(key: String, default: Float): Float =
        try { prefs.getFloat(key, default) } catch (_: ClassCastException) { super.getFloat(key, default) }
    override fun putFloat(key: String, value: Float) {
        val context = requireContext()
        val preferences = prefs
        AndroidWrittenAtStore.withLock {
            preferences.edit().putFloat(key, value).apply()
            AndroidWrittenAtStore.recordIfSeparate(context, name, preferences, key)
        }
    }

    /** 集合那一档直接用 `SharedPreferences.getStringSet`。 */
    override fun getStringSet(key: String): Set<String>? = prefs.getStringSet(key, null)?.toSet()

    override fun putStringSet(key: String, value: Set<String>) {
        val context = requireContext()
        val preferences = prefs
        AndroidWrittenAtStore.withLock {
            preferences.edit().putStringSet(key, LinkedHashSet(value)).apply()
            AndroidWrittenAtStore.recordIfSeparate(context, name, preferences, key)
        }
    }

    override fun remove(key: String) {
        val context = requireContext()
        val preferences = prefs
        AndroidWrittenAtStore.withLock {
            preferences.edit().remove(key).apply()
            AndroidWrittenAtStore.removeIfSeparate(context, name, preferences, key)
        }
    }

    override fun contains(key: String): Boolean = prefs.contains(key)

    /** `SharedPreferences.all` 的一次拷贝（`getAll` 已经返回快照）。 */
    override fun keys(): Set<String> = prefs.all.keys.toSet()

    override fun clear() {
        val context = requireContext()
        val preferences = prefs
        AndroidWrittenAtStore.withLock {
            // 只清这个 store 的文件 —— 与现在 :app 里各 Store 自己 clear 自己那份的语义一致
            preferences.edit().clear().apply()
            AndroidWrittenAtStore.clearStoreIfSeparate(context, name, preferences)
        }
    }

    override fun replaceAllDurably(entries: Map<String, String>) {
        val context = requireContext()
        val preferences = prefs
        AndroidWrittenAtStore.withLock {
            val previous = preferences.all.toMap()
            val editor = preferences.edit().clear()
            for ((key, value) in entries) {
                editor.putString(key, value)
            }
            if (!editor.commit()) {
                val rollback = preferences.edit().clear()
                for ((key, value) in previous) {
                    restoreEditorValue(rollback, key, value)
                }
                rollback.commit()
                error("偏好存储写入失败")
            }
            AndroidWrittenAtStore.clearStoreIfSeparate(context, name, preferences)
            for (key in entries.keys) {
                AndroidWrittenAtStore.recordIfSeparate(context, name, preferences, key)
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun restoreEditorValue(editor: SharedPreferences.Editor, key: String, value: Any?) {
        when (value) {
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is Set<*> -> editor.putStringSet(key, LinkedHashSet(value as Set<String>))
        }
    }
}

actual fun keyValueStore(name: String, retainCorruptCopy: Boolean): KeyValueStore = AndroidKeyValueStore(name)
