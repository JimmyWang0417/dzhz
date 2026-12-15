package com.xjtu.toolbox.desktop.jiaocai1

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.desktop.accountScopedStoreName
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfStore
import com.xjtu.toolbox.jiaocai1.JsonJiaocai1ShelfStore
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.dataRootOverride
import java.io.File

/** 书架的桌面实现：`jiaocai1_shelf<账号后缀>.properties`，读写见 [JsonJiaocai1ShelfStore]。 */
class DesktopJiaocai1ShelfStore(
    /** 存储；生产装配给的是那份 0600 的落盘文件（测试可传内存版做隔离）。 */
    store: KeyValueStore,
) : Jiaocai1ShelfStore by JsonJiaocai1ShelfStore(store) {

    /** 按账号打开独立的存储；旧的无后缀文件只在单账号时接收一次（见 [com.xjtu.toolbox.desktop.adoptLegacyRows]）。 */
    constructor(accountId: String? = AccountContext.activeAccountId) : this(
        store = com.xjtu.toolbox.desktop.adoptLegacyRows(
            com.xjtu.toolbox.platform.secureKeyValueStore(storeName(accountId)), STORE_NAME, JsonJiaocai1ShelfStore.KEY_ROWS, accountId,
        ),
    )

    companion object {
        /** 端内 store 名的基础部分；完整端内名见 [storeName]。 */
        const val STORE_NAME = "jiaocai1_shelf"

        /** 端内名（`jiaocai1_shelf<账号后缀>`）。 */
        fun storeName(accountId: String? = AccountContext.activeAccountId): String =
            accountScopedStoreName(STORE_NAME, accountId)
    }
}

/** 桌面缓存根目录（教材页图、助手附件图都在它下面）：`$XDG_CACHE_HOME/xjtu-dzhz`；设了数据根覆盖时落在 `<数据根>/cache`。 */
internal fun desktopCacheRoot(): File {
    val override = dataRootOverride
    if (override != null) return File(override, "cache")
    val base = System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }?.let(::File)
        ?: File(System.getProperty("user.home") ?: "/tmp", ".cache")
    return File(base, "xjtu-dzhz")
}
