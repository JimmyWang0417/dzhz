package com.xjtu.toolbox.sports

import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.reconciliationStore
import com.xjtu.toolbox.util.toHex

private fun journalName(accountId: String): String {
    require(accountId.isNotBlank())
    return "sports_pending_write_${base64UrlEncode(accountId.encodeToByteArray())}"
}

internal fun ktorSportsWriteStore(accountId: String): SportsWriteStore {
    val name = journalName(accountId)
    val store = reconciliationStore(name)
    val journal = object : SportsWriteJournal() {
        override val coordinationKey: Any = name
        override fun read(): String? = store.getString("pending")
        override fun write(text: String) = store.putString("pending", text)
    }
    return SportsWriteStore(journal) { casSha256(it).toHex() }
}
