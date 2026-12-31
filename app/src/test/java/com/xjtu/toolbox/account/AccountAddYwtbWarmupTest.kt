package com.xjtu.toolbox.account

import android.app.Application
import android.content.Context
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaCancelledException
import com.xjtu.toolbox.auth.PasswordInvalidatedException
import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.platform.initDataPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AccountAddYwtbWarmupTest {
    private lateinit var context: Context
    private lateinit var accounts: AccountStore
    private lateinit var sessions: SessionManager
    private lateinit var manager: AccountManager

    private class FakeSite(key: String, private val error: Throwable? = null) : SiteSession(key, key, mustUseWebVpn = false) {
        override suspend fun runLogin(username: String, password: String, backend: SessionBackend) {
            error?.let { throw it }
        }
    }

    private class Holder(private val sessions: SessionManager) : AppLoginStateHolder {
        override var accountId = ""
        override var savedUsername = ""
        override var savedPassword = ""
        override var accountType = AccountType.UNDERGRADUATE
        override var activeUsername = ""
        override var cachedNickname: String? = null
        override var ywtbUserInfo: com.xjtu.toolbox.ywtb.UserInfo? = null
        override var switchNotice: String? = null
        override fun clearInMemorySessionState() { accountId = ""; sessions.clearCredentials() }
        override fun loadIdentityFromAccount(account: Account) {
            accountId = account.accountId
            savedUsername = account.accountId
            activeUsername = account.accountId
            savedPassword = account.password
            AccountContext.activeAccountId = account.accountId
            sessions.setCredentials(account.accountId, account.password)
        }
        override suspend fun ensureCampusDetected() {}
        override fun consumeSwitchNotice(): String? = switchNotice.also { switchNotice = null }
    }

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        context = RuntimeEnvironment.getApplication()
        initAndroidPlatform(context)
        initDataPlatform(context)
        accounts = AccountStore()
        accounts.list().forEach { accounts.remove(it.accountId) }
        sessions = SessionManager()
        val holder = Holder(sessions)
        manager = AccountManager(context, accounts, {}, {}).also {
            it.sessionManager = sessions
            it.holder = holder
        }
    }

    @After fun tearDown() {
        AccountContext.activeAccountId = null
        accounts.list().forEach { accounts.remove(it.accountId) }
        Dispatchers.resetMain()
    }

    @Test fun addAccountSucceedsWhenYwtbHasNonCredentialError() = runTest {
        sessions.registerSites({ FakeSite(LoginType.JWXT.siteKey()) })
        sessions.registerSites({ FakeSite(LoginType.YWTB.siteKey(), IOException("登录失败：无法获取 YWTB ticket")) })

        val result = manager.addAccount("first-user", "synthetic-pwd", AccountType.UNDERGRADUATE)
        assertTrue(result.isSuccess)
        assertEquals("first-user", accounts.activeAccountId())
        assertFalse(manager.consumeReopenAccountsAfterFailedAdd())
    }

    @Test fun addAccountRollsBackAndRequestsReopenOnYwtbCredentialOrMfaFailure() = runTest {
        for ((suffix, error) in listOf(
            "pwd" to PasswordInvalidatedException("一网通办", "密码错误"),
            "mfa" to MfaCancelledException("一网通办"),
        )) {
            sessions.registerSites({ FakeSite(LoginType.JWXT.siteKey()) })
            sessions.registerSites({ FakeSite(LoginType.YWTB.siteKey(), error) })

            val id = "rollback-$suffix"
            val result = manager.addAccount(id, "synthetic-pwd", AccountType.UNDERGRADUATE)
            assertTrue("expected failure for $suffix", result.isFailure)
            assertNull(accounts.get(id))
            assertTrue(manager.reopenAccountsAfterFailedAdd)
            assertTrue(manager.consumeReopenAccountsAfterFailedAdd())
            assertFalse(manager.consumeReopenAccountsAfterFailedAdd())
        }
    }
}
