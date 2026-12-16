package com.xjtu.toolbox.account

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.fail

class AccountLoginActionTest {
    private fun browser(
        services: List<String> = emptyList(),
        busy: Boolean = false,
        login: () -> Unit = { fail("不应启动登录") },
    ) = BrowserAccountSession(
        service = "教务",
        signedInServices = services,
        busy = busy,
        login = login,
        logout = { fail("不应清除会话") },
        website = { fail("不应直接打开网站") },
    )

    @Test
    fun browserLoginNeverOpensCredentialDialog() {
        var logins = 0
        val browser = browser(services = listOf("图书馆")) { logins++ }
        val login = accountLoginAction(true, browser) { fail("网页认证不能显示密码表单") }
        assertNotNull(login).invoke()
        assertEquals(1, logins)
    }

    @Test
    fun browserOnlyOffersLoginForAnUnverifiedServiceAndIgnoresRepeatedTapsWhileBusy() {
        val active = browser(services = listOf("图书馆", "教务"))
        assertNull(accountLoginAction(true, active) { fail("已登录") })
        val busy = browser(busy = true)
        assertNotNull(accountLoginAction(true, busy) { fail("正在验证") }).invoke()
        assertNull(accountLoginAction(false, browser()) { fail("不允许新增账号") })
    }

    @Test
    fun savedAccountsRetainTheirAddDialogAndReadOnlyMode() {
        var dialogs = 0
        assertNotNull(accountLoginAction(true, null) { dialogs++ }).invoke()
        assertEquals(1, dialogs)
        assertNull(accountLoginAction(false, null) { fail("不允许新增账号") })
    }
}
