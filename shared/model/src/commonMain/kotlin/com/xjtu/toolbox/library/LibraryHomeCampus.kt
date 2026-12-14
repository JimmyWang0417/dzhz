package com.xjtu.toolbox.library

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/**
 * 「切到别的校区看一眼、再切回来」时账号原本在哪个校区。图书馆系统里的校区是账号级的服务端状态：
 * 切走前写下，切回后清掉；中途进程被杀，下次图书馆页或小岱查询时先切回去。图书馆页与小岱共用这一份。
 */
class LibraryHomeCampus(private val store: KeyValueStore, private val accountSuffix: String) {

    /** 还没切回去的原校区；null = 没有。 */
    fun pending(): LibraryCampus? = LibraryCampus.byId(store.getString(KEY + accountSuffix))

    /** 切走前记下原校区（[home] 为 null = 已经切回，清掉）。必须落盘成功再去切。 */
    fun remember(home: LibraryCampus?) = store.putStringDurably(KEY + accountSuffix, home?.id)

    companion object {
        const val PREF_NAME = "library_favorites"
        private const val KEY = "pending_home_campus"

        fun forActiveAccount() = LibraryHomeCampus(keyValueStore(PREF_NAME), AccountContext.safeSuffix())
    }
}
