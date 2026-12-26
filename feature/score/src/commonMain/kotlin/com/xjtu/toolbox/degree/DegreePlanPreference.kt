package com.xjtu.toolbox.degree

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.cache.DemoData
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.Sha256
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

internal fun degreeAccount(source: DegreeSource): String? = if (source is DemoData) DEMO_ACCOUNT_ID else {
    AccountContext.activeAccountId?.takeUnless {
        it.isBlank() || it == DEMO_ACCOUNT_ID || it == AccountContext.unverifiedAccountId
    }
}

internal fun degreeViewModelKey(source: DegreeSource): String {
    val owner = degreeAccount(source)?.let { Sha256.hex(it) }
    return "degree:$owner:${AccountContext.switchEpoch}"
}

/** 只记下一次要打开的目录项。沿用按账号清理的 degree 存储，不保存报告或成绩。 */
internal class DegreePlanPreference(account: String, private val openStore: (String) -> KeyValueStore) {
    private val storeName = "degree" + AccountContext.suffixFor(account)
    // suffixFor 会把连字符和下划线都写成下划线，键还要区分原始账号。
    private val key = "default_plan_" + Sha256.hex(account)

    fun load(fallback: DegreePlanSummary? = null): DegreePlanSummary? = storageResult {
        val stored = openStore(storeName).getString(key) ?: return@storageResult null
        val fields = AppJson.parseToJsonElement(stored).jsonObject
        fun text(name: String) = (fields[name] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        DegreePlanSummary(text("code"), text("name"), text("college"), text("grade"))
            .takeIf { it.code.isNotBlank() && it.name.isNotBlank() } ?: fallback
    }.getOrElse { fallback }

    fun save(plan: DegreePlanSummary?): Boolean = storageResult {
        val value = plan?.let {
            buildJsonObject {
                put("code", it.code)
                put("name", it.name)
                put("college", it.college)
                put("grade", it.grade)
            }.toString()
        }
        val store = openStore(storeName)
        val previous = store.getString(key)
        val write = storageResult { store.putStringDurably(key, value) }
        val actual = store.getString(key)
        // Web 先改主键再改时间戳。只撤销本次的半笔写入，避免覆盖另一个标签页的新选择。
        if (write.isFailure && actual == value && previous != value) {
            store.putStringDurably(key, previous)
        }
        write.isSuccess && actual == value
    }.getOrDefault(false)

    // Wasm 的 JsException 直接继承 Throwable。取消和严重错误仍交给上层。
    private inline fun <T> storageResult(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (failure: Throwable) {
        if (failure is CancellationException || failure is Error) throw failure
        Result.failure(failure)
    }
}
