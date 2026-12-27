package com.xjtu.toolbox.archive

/** 端内 store 投影。 */
interface ArchiveStoreBackend {
    /** 端上真实存在的 store 名（原样，含后缀，如 `schedule_cache_2253415556`）。 */
    fun storeNames(): List<String>

    /** 读一个 store 的全部键；不存在 ⇒ null。 */
    fun readStore(rawName: String): StoreSnapshot?

    /** 一次导出全部存储；浏览器可在一次枚举中按存储名分组。 */
    fun readAllStores(): List<StoreSnapshot> = storeNames().mapNotNull(::readStore)

    /** 端上存在的 store 里，registry 标了「不进档案」的。 */
    fun excludedNames(): List<String> = emptyList()
}

/** 本端的 store 投影（三个 actual）。 */
expect fun archiveStoreBackend(): ArchiveStoreBackend

/** 本端「数据根目录」的绝对路径。 */
expect fun archiveDataRoot(): String?
