package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.reconciliationStore
import com.xjtu.toolbox.sports.SportsWriteJournal
import com.xjtu.toolbox.sports.SportsWriteStore
import com.xjtu.toolbox.util.toHex

internal class HarmonySports(accounts: KtorAccounts, epoch: Long) {
    val sports: CampusSportsSource = CampusSportsService(object : CampusSportsTransport {
        override suspend fun moduleUrl(module: SportsFitnessModule) =
            accounts.withAccount(epoch) { it.sportsModule(module) }

        override suspend fun request(path: String, fields: Map<String, Any>, legacy: Boolean, write: Boolean) =
            accounts.withAccount(epoch) { it.sportsCall(path, fields, legacy, write) }
    })

    val fitness: FitnessSource = FitnessScoreSource { path, fields, legacy ->
        accounts.withAccount(epoch) { it.fitnessScoreBody(path, fields, legacy) }
    }
}

private fun journalName(accountId: String): String {
    require(accountId.isNotBlank())
    return "sports_pending_write_${base64UrlEncode(accountId.encodeToByteArray())}"
}

internal fun sportsWriteStore(accountId: String): SportsWriteStore {
    val name = journalName(accountId)
    val store = reconciliationStore(name)
    val journal = object : SportsWriteJournal() {
        override val coordinationKey: Any = name
        override fun read(): String? = store.getString("pending")
        override fun write(text: String) = store.putString("pending", text)
    }
    return SportsWriteStore(journal) { casSha256(it).toHex() }
}
