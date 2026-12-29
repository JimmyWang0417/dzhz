package com.xjtu.toolbox.account

import com.xjtu.toolbox.account.l10n.AccountStrings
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
    private fun demoAccount(): Account =
        Account(accountId = DEMO_ACCOUNT_ID, nickname = AccountStrings.current.demoAccountName)

    override fun accountList(): List<Account> =
        real?.accountList().orEmpty() + listOfNotNull(demoAccount().takeIf { isAdded() })

    override suspend fun switchTo(accountId: String): Account? {
        if (accountId == DEMO_ACCOUNT_ID) {
            if (!isAdded()) return null
            if (!onSelect()) throw DemoAccountSaveFailure()
            return demoAccount()
        }
        val switched = real?.switchTo(accountId) ?: return null
        if (isSelected() && !onLeave()) throw DemoAccountSaveFailure()
        return switched
    }

    override suspend fun addAccount(username: String, password: String, accountType: AccountType): Result<Account> {
        if (username.trim() == DEMO_ACCOUNT_ID) {
            return Result.failure(DemoInputFailure(AccountStrings.current.enterCampusAccount))
        }
        return real?.addAccount(username, password, accountType)
            ?: Result.failure(DemoUnavailableFailure(AccountStrings.current.cannotAddRealAccount))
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

private class DemoAccountSaveFailure(
    message: String = AccountStrings.current.demoSaveFailed,
) : IllegalStateException(message), UserFacingFailure

private class DemoInputFailure(message: String) : IllegalArgumentException(message), UserFacingFailure

private class DemoUnavailableFailure(message: String) : IllegalStateException(message), UserFacingFailure
