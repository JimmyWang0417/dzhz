package com.xjtu.toolbox.archive

import android.content.Context
import android.content.SharedPreferences
import com.xjtu.toolbox.platform.AndroidWrittenAtStore
import com.xjtu.toolbox.platform.androidPlatformContext
import java.io.File

/** Android 侧的 store 投影（只读）。 */
class AndroidPrefsBackend(
    private val prefsOf: (String) -> SharedPreferences,
    private val namesOf: () -> List<String>,
    private val writtenAtOf: (String) -> Map<String, Long> = { emptyMap() },
) : ArchiveStoreBackend {

    override fun storeNames(): List<String> =
        namesOf().filterNot { it == ArchiveRegistry.WRITTEN_AT_STORE }.sorted()

    override fun readStore(rawName: String): StoreSnapshot? {
        val prefs = prefsOf(rawName)
        val (all, writtenAt) = AndroidWrittenAtStore.withLock {
            val snapshot = prefs.all
            val timestamps = if (rawName != ArchiveRegistry.WRITTEN_AT_STORE && !ArchiveRegistry.isExcluded(rawName)) {
                writtenAtOf(rawName)
            } else {
                emptyMap()
            }
            snapshot to timestamps
        }
        val keys = linkedMapOf<String, StoreValue>()
        all.forEach { (key, value) ->
            keys[key] = when (value) {
                is String -> StoreValue.S(value)
                is Boolean -> StoreValue.B(value)
                is Int -> StoreValue.I(value)
                is Long -> StoreValue.L(value)
                is Float -> StoreValue.F(value)
                is Set<*> -> StoreValue.SetValue(value.map { it as String })
                // v 不可为 null，三端 putString(key, null) 都等于删键 ⇒ null 值不会出现在 keys 里
                else -> return@forEach
            }
        }
        return StoreSnapshot(rawName, keys, writtenAt)
    }
}

actual fun archiveDataRoot(): String? = androidPlatformContext()?.filesDir?.absolutePath

actual fun archiveStoreBackend(): ArchiveStoreBackend = AndroidPrefsBackend(
    prefsOf = { name ->
        val context = androidPlatformContext()
            ?: error("initAndroidPlatform(context) 还没被调用 —— 见 :core 的 platform/KeyValueStore.android.kt") // l10n-ignore
        context.getSharedPreferences(name, Context.MODE_PRIVATE)
    },
    namesOf = {
        val context = androidPlatformContext()
        if (context == null) emptyList() else context.sharedPrefsFileNames()
    },
)

/** `shared_prefs/<name>.xml` → store 名。`<name>.xml.bak` 这类备份残片不参与（`endsWith(".xml")` 已排除）。 */
private fun Context.sharedPrefsFileNames(): List<String> {
    val dir = File(applicationInfo.dataDir, "shared_prefs")
    val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".xml") } ?: return emptyList()
    return files.map { it.name.removeSuffix(".xml") }
        .filterNot { it == ArchiveRegistry.WRITTEN_AT_STORE }
        .sorted()
}
