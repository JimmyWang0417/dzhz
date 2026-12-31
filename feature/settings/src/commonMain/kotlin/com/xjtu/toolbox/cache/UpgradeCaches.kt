package com.xjtu.toolbox.cache

import com.xjtu.toolbox.archive.ArchiveStoreBackend
import com.xjtu.toolbox.archive.archiveStoreBackend
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.keyValueStore

/**
 * 换了版本就清掉能重新取回的缓存（课表、考试、成绩、学堂列表、小岱上次的回复等）。
 *
 * 这些数据下次联网就有，换版本时整体丢掉最省心：以后数据格式改了，不用考虑旧缓存读不读得懂。
 * 账号、登录状态、自建日程、待办、收藏、校园卡和图书馆记录各有各的存储，不在这里，一律不动。
 *
 * 各端只报自己的版本标识。必须在任何读缓存、导入存档之前调用。
 */
object UpgradeCaches {
    /** 记版本标识的存储，各端同名；存档里登记为端内私有。 */
    const val META_STORE = "data_cache_meta"
    const val KEY_BUILD = "install_stamp"
    private const val CACHE_STORE = "schedule_cache"
    private const val TAG = "UpgradeCaches"

    /** 和上次记下的版本标识 [saved] 不同就 [clear]。没清干净（返回 false）不 [record]，下次启动再清。返回这次清了没有。 */
    fun sweep(build: String, saved: String?, record: (String) -> Unit, clear: () -> Boolean): Boolean {
        if (saved == build) return false
        if (!clear()) {
            Log.w(TAG, "build changed -> $build, not fully cleared, will retry next launch")
            return false
        }
        // 标识写不进去（磁盘满）不能拦住启动，下次再清一遍
        runCatching { record(build) }.onFailure { Log.w(TAG, "build not recorded", it) }
        Log.i(TAG, "build changed -> $build, caches cleared")
        return true
    }

    /**
     * 缓存放在键值存储里的端（iOS、桌面、网页）：每个账号一份 `schedule_cache<账号后缀>`，本机有几份清几份。
     * [open] 要用这一端平时打开它的那个函数，免得内存里还留着旧的。
     */
    fun sweepStores(
        build: String,
        backend: ArchiveStoreBackend = archiveStoreBackend(),
        meta: KeyValueStore = keyValueStore(META_STORE),
        open: (String) -> KeyValueStore = { keyValueStore(it) },
    ): Boolean = sweep(build, meta.getString(KEY_BUILD), { meta.putString(KEY_BUILD, it) }) {
        backend.storeNames().filter { it.startsWith(CACHE_STORE) }.all { name ->
            runCatching { open(name).clear() }.onFailure { Log.w(TAG, "clear $name failed", it) }.isSuccess
        }
    }
}
