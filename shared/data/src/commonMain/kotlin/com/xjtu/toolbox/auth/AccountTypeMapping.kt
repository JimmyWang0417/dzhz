package com.xjtu.toolbox.auth

/** 账号身份（`:shared:model`）→ CAS 登录用的账号类型。两个枚举同义，转换只在这里写一份。 */
fun AccountType.toXjtuLoginAccountType(): XJTULogin.AccountType = when (this) {
    AccountType.UNDERGRADUATE -> XJTULogin.AccountType.UNDERGRADUATE
    AccountType.POSTGRADUATE -> XJTULogin.AccountType.POSTGRADUATE
}

/** [toXjtuLoginAccountType] 的反向。 */
fun XJTULogin.AccountType.toCoreAccountType(): AccountType = when (this) {
    XJTULogin.AccountType.UNDERGRADUATE -> AccountType.UNDERGRADUATE
    XJTULogin.AccountType.POSTGRADUATE -> AccountType.POSTGRADUATE
}
