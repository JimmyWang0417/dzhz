package com.xjtu.toolbox.desktop.media

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.desktop.accountScopedStoreName
import com.xjtu.toolbox.media.DownloadTaskStore
import com.xjtu.toolbox.media.JsonDownloadTaskStore
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore

/** 桌面的下载任务表：`download_tasks<账号后缀>.properties`，表的读写见 [JsonDownloadTaskStore]。 */
class DesktopDownloadTaskStore(
    /** 存储；生产装配给的是那份 0600 的落盘文件（测试可传内存版做隔离）。 */
    store: KeyValueStore,
) : DownloadTaskStore by JsonDownloadTaskStore(store) {

    /** 按账号打开独立的存储；旧的无后缀文件只在单账号时接收一次（见 [com.xjtu.toolbox.desktop.adoptLegacyRows]）。 */
    constructor(accountId: String? = AccountContext.activeAccountId) : this(
        store = com.xjtu.toolbox.desktop.adoptLegacyRows(
            secureKeyValueStore(storeName(accountId)), STORE_NAME, JsonDownloadTaskStore.KEY_ROWS, accountId,
        ),
    )

    companion object {
        /** 端内 store 名的基础部分；完整端内名见 [storeName]。 */
        const val STORE_NAME = "download_tasks"

        /** 端内名（`download_tasks<账号后缀>`）。 */
        fun storeName(accountId: String? = AccountContext.activeAccountId): String =
            accountScopedStoreName(STORE_NAME, accountId)
    }
}
