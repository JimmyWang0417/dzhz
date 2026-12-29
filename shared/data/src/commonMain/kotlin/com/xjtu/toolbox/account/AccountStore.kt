package com.xjtu.toolbox.account

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray

/**
 * 多账号持久化存储。
 *
 * 单一密文键值存储 `xjtu_accounts` 内存放：
 *  - `accounts`        JSON 数组，全部 [Account]
 *  - `active_account`  当前激活 accountId
 *  - `migration_done`  旧单账号数据迁移是否已完成（幂等防重入）
 *
 * 线程安全：所有实例共用一把锁，整个账号表的读改写必须在锁内完成。
 *
 * ⚠️ 文件名与键名一个都不能改，改了所有人要重登（与 `secureKeyValueStore` 那条红线同源）。
 */
class AccountStore internal constructor(openStore: () -> KeyValueStore) {
    constructor() : this({ secureKeyValueStore(FILE_NAME) })

    private val prefs by lazy(openStore)

    /** 全部账号。展示时，暂时读不到账号表也能继续。 */
    fun list(): List<Account> = synchronizedBlock(lock) { readAccountsOrNull().orEmpty() }

    fun get(accountId: String): Account? = list().firstOrNull { it.accountId == accountId }

    /** 执行关联数据清理前按写入规则检查整张账号表，不能跳过损坏的记录。 */
    internal fun getForWrite(accountId: String): Account? = synchronizedBlock(lock) {
        readAccounts(forWrite = true).firstOrNull { it.accountId == accountId }
    }

    fun activeAccountId(): String? = synchronizedBlock(lock) { prefs.getString(KEY_ACTIVE) }

    /** 只有整张账号表均可解码、只保存了当前账号时才允许兼容旧网页存储。 */
    fun isOnlyActiveAccount(accountId: String): Boolean = synchronizedBlock(lock) {
        accountId.isNotBlank() && prefs.getString(KEY_ACTIVE) == accountId &&
            readAccounts(forWrite = true).singleOrNull()?.accountId == accountId
    }

    fun activeAccount(): Account? = synchronizedBlock(lock) {
        val accountId = prefs.getString(KEY_ACTIVE) ?: return@synchronizedBlock null
        readAccountsOrNull()?.firstOrNull { it.accountId == accountId }
    }

    /**
     * upsert 一个账号（按 accountId 去重），并可选设为激活。
     * 任何写入前都要确认整张账号表可读。显示时可以跳过损坏项，写回时不能丢失原记录。
     */
    fun upsert(account: Account, setActive: Boolean = false): Unit = synchronizedBlock(lock) {
        val list = readAccounts(forWrite = true).toMutableList()
        val idx = list.indexOfFirst { it.accountId == account.accountId }
        if (idx >= 0) list[idx] = account else list.add(account)
        writeAccounts(list)
        if (setActive) prefs.putString(KEY_ACTIVE, account.accountId)
    }

    fun setActive(accountId: String) = synchronizedBlock(lock) {
        prefs.putString(KEY_ACTIVE, accountId)
    }

    fun clearActive() = synchronizedBlock(lock) { prefs.remove(KEY_ACTIVE) }

    fun remove(accountId: String): Unit = synchronizedBlock(lock) {
        val list = readAccountsOrNull(forWrite = true)
        if (list != null && list.any { it.accountId == accountId }) {
            writeAccounts(list.filterNot { it.accountId == accountId })
        }
        // 表暂时不可读时仍允许清掉匹配的激活指针。
        if (prefs.getString(KEY_ACTIVE) == accountId) prefs.remove(KEY_ACTIVE)
    }

    /** 更新单个账号的局部字段，返回更新后的账号。 */
    fun update(accountId: String, block: (Account) -> Account): Account? = synchronizedBlock(lock) {
        val list = readAccountsOrNull(forWrite = true)?.toMutableList() ?: return@synchronizedBlock null
        val idx = list.indexOfFirst { it.accountId == accountId }
        if (idx < 0) return@synchronizedBlock null
        val updated = block(list[idx])
        list[idx] = updated
        writeAccounts(list)
        updated
    }

    var migrationDone: Boolean
        get() = synchronizedBlock(lock) { prefs.getBoolean(KEY_MIGRATION_DONE, false) }
        set(value) = synchronizedBlock(lock) { prefs.putBoolean(KEY_MIGRATION_DONE, value) }

    fun isEmpty(): Boolean = list().isEmpty()

    private fun readAccounts(forWrite: Boolean = false): List<Account> {
        val raw = prefs.getString(KEY_ACCOUNTS) ?: return emptyList()
        return decodeAccounts(raw, forWrite)
    }

    private fun readAccountsOrNull(forWrite: Boolean = false): List<Account>? = try {
        readAccounts(forWrite)
    } catch (e: SecureStoreUnavailable) {
        throw e
    } catch (_: Exception) {
        Log.w(TAG, "账号表读取失败") // l10n-ignore
        null
    }

    private fun writeAccounts(list: List<Account>) {
        prefs.putString(KEY_ACCOUNTS, AppJson.encodeToString(list))
    }

    companion object {
        private val lock = Any()

        /** 逐条解码：某一条坏了只丢那一条，缺学号的条目没法用也丢掉。 */
        internal fun decodeAccounts(raw: String, forWrite: Boolean = false): List<Account> {
            val rows = runCatching { AppJson.parseToJsonElement(raw).jsonArray }.getOrNull()
            val accounts = rows.orEmpty()
                .mapNotNull { el -> runCatching { AppJson.decodeFromJsonElement<Account>(el) }.getOrNull() }
                .filter { it.accountId.isNotBlank() }
            // 只读展示时跳过坏条目，修改账号和清理关联数据必须能解码整表。
            if (forWrite && rows?.size != accounts.size) throw SecureStoreUnavailable("decode", -1)
            return accounts
        }

        private const val TAG = "AccountStore"
        /** 密文存储的文件名。 */
        const val FILE_NAME = "xjtu_accounts"
        private const val KEY_ACCOUNTS = "accounts"
        private const val KEY_ACTIVE = "active_account"
        private const val KEY_MIGRATION_DONE = "migration_done"

        // 只有这些固定键名可作为未加密的系统存储别名。账号标识和其他值不得写入别名。
        internal fun isStorageKey(key: String) =
            key == KEY_ACCOUNTS || key == KEY_ACTIVE || key == KEY_MIGRATION_DONE
    }
}

/**
 * 小组件、后台广播拉起的进程不经过界面，[AccountContext.activeAccountId] 还是 null，读到的是匿名空间。
 * 这类入口先调它从 [AccountStore] 恢复激活账号。
 */
fun AccountContext.restoreIfNeeded() {
    if (activeAccountId != null) return
    runCatching { AccountStore().activeAccountId()?.let { activeAccountId = it } }
}
