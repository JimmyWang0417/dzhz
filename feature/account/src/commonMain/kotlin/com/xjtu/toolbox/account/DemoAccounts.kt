package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.error.UserFacingFailure

/** A local row handle. It is never written to the campus account store or sent to a server. */
val Account.isDemoAccount: Boolean get() = accountId == DEMO_ACCOUNT_ID

class DemoAccountsController(
    private val real: AccountsController?,
    private val isAdded: () -> Boolean,
    private val isSelected: () -> Boolean,
    private val onSelect: () -> Boolean,
    private val onLeave: () -> Boolean,
    private val onRemove: () -> Boolean,
) : AccountsController {
    private val demo = Account(accountId = DEMO_ACCOUNT_ID, nickname = "小岱")

    override fun accountList(): List<Account> = real?.accountList().orEmpty() + listOfNotNull(demo.takeIf { isAdded() })

    override suspend fun switchTo(accountId: String): Account? {
        if (accountId == DEMO_ACCOUNT_ID) {
            if (!isAdded()) return null
            if (!onSelect()) throw DemoAccountSaveFailure()
            return demo
        }
        val switched = real?.switchTo(accountId) ?: return null
        if (isSelected() && !onLeave()) throw DemoAccountSaveFailure()
        return switched
    }

    override suspend fun addAccount(username: String, password: String, accountType: AccountType): Result<Account> {
        if (username.trim() == DEMO_ACCOUNT_ID) return Result.failure(IllegalArgumentException("请输入校园账号"))
        return real?.addAccount(username, password, accountType)
            ?: Result.failure(IllegalStateException("当前无法添加真实账号"))
    }

    override suspend fun updatePassword(accountId: String, newPassword: String) {
        if (accountId != DEMO_ACCOUNT_ID) real?.updatePassword(accountId, newPassword)
    }

    override suspend fun removeAccount(accountId: String, deleteCache: Boolean): Boolean {
        if (accountId != DEMO_ACCOUNT_ID) return real?.removeAccount(accountId, deleteCache) == true
        if (!isAdded()) return false
        if (!onRemove()) throw DemoAccountSaveFailure()
        return true
    }
}

private class DemoAccountSaveFailure : IllegalStateException("保存失败，请重试"), UserFacingFailure
