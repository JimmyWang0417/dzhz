package com.xjtu.toolbox.account

/** 标记一次已提交的账号激活，切走再切回同一账号也会换代。 */
internal data class AccountActivation(val accountId: String, val epoch: Long)

internal fun AccountActivation.matches(current: AccountActivation?): Boolean = this == current
