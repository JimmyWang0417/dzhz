package com.xjtu.toolbox.data

import android.content.SharedPreferences

/** 兼容归档和各端共用的键值接口，只把指定集合投影为有序记录。 */
internal class RecordPreferences(
    private val backend: RecordStorage,
    private val store: String,
    private val prefs: SharedPreferences,
) : SharedPreferences by prefs {
    private fun managed(key: String) = RecordCodec.handles(store, key)

    override fun getString(key: String, defValue: String?): String? =
        if (managed(key)) backend.readPreference(store, key, prefs) ?: defValue else prefs.getString(key, defValue)

    override fun contains(key: String) = prefs.contains(key) || managed(key) && key in backend.keys(store)

    override fun getAll(): Map<String, *> = buildMap<String, Any?> {
        putAll(prefs.all)
        for (key in backend.keys(store)) put(key, getString(key, null))
    }

    override fun edit(): SharedPreferences.Editor = Editor(prefs.edit())

    private inner class Editor(private val other: SharedPreferences.Editor) : SharedPreferences.Editor {
        private var wipe = false
        private val changes = mutableMapOf<String, String?>()
        private var mixed = false

        override fun clear() = apply {
            wipe = true
            other.clear()
            mixed = true
        }

        override fun remove(key: String) = putString(key, null)

        override fun putString(key: String, value: String?) = apply {
            if (managed(key)) changes[key] = value else {
                other.putString(key, value)
                mixed = true
            }
        }

        private fun ordinary(key: String, action: SharedPreferences.Editor.() -> Unit) = apply {
            require(!managed(key))
            other.action()
            mixed = true
        }

        override fun putBoolean(key: String, value: Boolean) = ordinary(key) { putBoolean(key, value) }
        override fun putInt(key: String, value: Int) = ordinary(key) { putInt(key, value) }
        override fun putLong(key: String, value: Long) = ordinary(key) { putLong(key, value) }
        override fun putFloat(key: String, value: Float) = ordinary(key) { putFloat(key, value) }
        override fun putStringSet(key: String, values: Set<String>?) = ordinary(key) { putStringSet(key, values) }

        override fun commit(): Boolean {
            if (wipe || changes.isNotEmpty()) backend.update(store, prefs, wipe, changes)
            wipe = false
            changes.clear()
            val ok = !mixed || other.commit()
            mixed = false
            return ok
        }

        override fun apply() {
            // 草稿、已读指纹等普通偏好仍使用原来的异步写入。
            if (!wipe && changes.isEmpty()) {
                if (mixed) other.apply()
                mixed = false
            } else check(commit())
        }
    }
}
