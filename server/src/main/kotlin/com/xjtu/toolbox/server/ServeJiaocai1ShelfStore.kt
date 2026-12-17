package com.xjtu.toolbox.server

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfStore
import com.xjtu.toolbox.jiaocai1.JsonJiaocai1ShelfStore
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore

/**
 * serve 侧的教材书架（`docs/api-contract.md`）：serve 进程装真的那一层，浏览器只当界面，书架跟着账号走。
 * 读写与桌面同一份（[JsonJiaocai1ShelfStore]），店名用自己的 `serve_jiaocai1_shelf<账号后缀>`。
 * web 的档案导出读不到 serve 侧的东西，所以书架这一族在 web 的档案里不落地（契约里记着）。
 */
internal class ServeJiaocai1ShelfStore(
    store: KeyValueStore = secureKeyValueStore(storeName(AccountContext.activeAccountId)),
) : Jiaocai1ShelfStore by JsonJiaocai1ShelfStore(store) {

    companion object {
        /** 端内店名的基础部分（账号后缀见 [storeName]）。 */
        const val STORE_NAME = "serve_jiaocai1_shelf"

        /** 那一行的键（整份 JSON 数组）。 */
        const val KEY_ROWS = JsonJiaocai1ShelfStore.KEY_ROWS

        /** 端内名 = `serve_jiaocai1_shelf<账号后缀>`。 */
        fun storeName(accountId: String? = AccountContext.activeAccountId): String =
            STORE_NAME + AccountContext.suffixFor(accountId)
    }
}
