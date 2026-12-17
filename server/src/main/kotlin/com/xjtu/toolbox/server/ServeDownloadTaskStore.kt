package com.xjtu.toolbox.server

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.media.DownloadTaskStore
import com.xjtu.toolbox.media.JsonDownloadTaskStore
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore

/**
 * serve 侧的下载登记表（`docs/api-contract.md`）。读写与桌面同一份（[JsonDownloadTaskStore]），
 * 但用自己的店名 `serve_download_tasks<账号后缀>`：两个进程不共写一个文件，两边的列表也就不共享（契约里如实写了）。
 */
internal class ServeDownloadTaskStore(
    store: KeyValueStore = secureKeyValueStore(storeName(AccountContext.activeAccountId)),
) : DownloadTaskStore by JsonDownloadTaskStore(store) {

    companion object {
        /** 端内店名的基础部分（账号后缀见 [storeName]）。 */
        const val STORE_NAME = "serve_download_tasks"

        /** 那一行的键（一行一条任务，值是一个 JSON 数组）。 */
        const val KEY_ROWS = JsonDownloadTaskStore.KEY_ROWS

        /** 端内名 = `serve_download_tasks<账号后缀>`。 */
        fun storeName(accountId: String? = AccountContext.activeAccountId): String =
            STORE_NAME + AccountContext.suffixFor(accountId)
    }
}
