package com.xjtu.toolbox.hello

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.Serializable
import kotlin.time.Clock

/** 档案里见到的一次专业：何时第一次见到、专业、学院。 */
@Serializable
data class MajorRecord(val at: Long, val profession: String, val department: String = "")

/** 只在原档案更新时记录专业变化。调用方在已有的档案刷新锁内写入。 */
object MajorHistoryStore {
    private const val KEY = "records"
    private const val MAX = 20

    private fun store(account: String?) = keyValueStore("major_history${AccountContext.suffixFor(account)}")

    fun read(account: String?): List<MajorRecord> =
        runCatching { AppJson.decodeFromString<List<MajorRecord>>(store(account).getString(KEY) ?: "[]") }.getOrDefault(emptyList())

    /** 只追加新专业。第一次记录时用更新前的档案补上上一条。 */
    fun observe(account: String?, previous: HelloProfile?, current: HelloProfile) {
        val now = current.profession() ?: return
        val list = read(account).toMutableList()
        if (list.lastOrNull()?.profession == now) return
        if (list.isEmpty()) previous?.profession()?.takeIf { it != now }?.let {
            list += MajorRecord(previous.fetchedAt, it, previous.departmentName.trim())
        }
        list += MajorRecord(current.fetchedAt.takeIf { it > 0 } ?: Clock.System.now().toEpochMilliseconds(),
            now, current.departmentName.trim())
        store(account).putString(KEY, AppJson.encodeToString(list.takeLast(MAX)))
    }

    fun clear(account: String) = store(account).remove(KEY)

    private fun HelloProfile.profession() = professionName.trim().takeIf { it.isNotEmpty() }
}
