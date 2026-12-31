package com.xjtu.toolbox.home

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountManager
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.AppLoginStateHolder
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.hello.HelloProfileStore
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsDueStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.platform.initDataPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.IOException
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/** 首页后台刷新什么时候该停手：撞上短信验证停下整轮，档案取不到歇半小时。 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HomeLoginRestTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val account = "home-rest-test"
    private lateinit var sessions: SessionManager

    private class FakeSite(key: String, private val login: () -> Unit) : SiteSession(key, key, mustUseWebVpn = false) {
        override suspend fun runLogin(username: String, password: String, backend: SessionBackend) = login()
    }

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        initAndroidPlatform(app)
        initDataPlatform(app)
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val online = ShadowNetworkCapabilities.newInstance()
        shadowOf(online).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, online)
        sessions = SessionManager()
    }

    @After fun tearDown() {
        CasGate.recordSuccess(account)
        AccountContext.activeAccountId = null
        AccountStore().let { store -> store.list().forEach { store.remove(it.accountId) } }
        DataCache(app, account).clearAll()
        Dispatchers.resetMain()
    }

    @Test fun smsVerificationStopsTheRoundAndExplainsItOnTheCards() = runBlocking {
        val logins = AtomicInteger()
        LoginType.entries.forEach { type ->
            sessions.register(FakeSite(type.siteKey()) {
                logins.incrementAndGet()
                CasGate.markVerificationRequired(account)
                throw MfaRequiredException(type.siteKey())
            })
        }
        AccountContext.activeAccountId = account
        sessions.setCredentials(account, "synthetic")
        // 公开信息的卡片都当作刚取过，这一轮只剩要登录的
        HomeStatsRefresher.publicRoutes.forEach { HomeStats.markFetched(app, it, account) }
        HomeStatsRefresher.firstRunInProcess = false
        HomeStats.push(app, AppRoute.Attendance, "95%", "旧数据", accountId = account)

        HomeStatsRefresher.refreshDue(app, sessions)

        assertEquals("撞上一次就不该再替用户登别的站点", 1, logins.get())
        val shown = HomeStats.collect(app, null)
        assertEquals("95%", shown[AppRoute.Attendance.id]?.value)
        assertEquals("点开完成短信验证后更新", shown[AppRoute.Attendance.id]?.detail)
        assertEquals("需要短信验证", shown[AppRoute.JwappScore.id]?.value)

        // 用户在前台登录成功：提示马上撤掉，旧数据还在；等着的卡片不等退避
        CasGate.recordSuccess(account)
        assertEquals("旧数据", HomeStats.collect(app, null)[AppRoute.Attendance.id]?.detail)
        assertFalse(CasGate.needsVerification(account))
        assertTrue(HomeStats.isVerificationPending(app, AppRoute.Attendance, account))

        // 补取时站点还在冷却：标记要留着，不然冷却过了还得等满半小时
        LoginType.entries.forEach { sessions.reportLoginFailure(it.siteKey()) }
        HomeStatsRefresher.refreshDue(app, sessions)
        assertEquals("冷却中不登录", 1, logins.get())
        assertTrue(HomeStats.isVerificationPending(app, AppRoute.Attendance, account))
    }

    @Test fun pendingHomeworkIsNotCheckedOnceTheRoundIsWaitingForSms() = runBlocking {
        val logins = mutableListOf<LoginType>()
        LoginType.entries.forEach { type ->
            sessions.register(FakeSite(type.siteKey()) {
                logins += type
                throw MfaRequiredException(type.siteKey())
            })
        }
        AccountContext.activeAccountId = account
        sessions.setCredentials(account, "synthetic")
        // 思源那张卡刚取过，还有一份没交的作业；别的要登录的卡都到期了
        (HomeStatsRefresher.publicRoutes + AppRoute.Lms()).forEach { HomeStats.markFetched(app, it, account) }
        LmsDueStore.save(
            listOf(LmsDue(courseId = 1, activityId = 1, title = "作业", deadline = Instant.now().plusSeconds(3600).toString())),
            account,
        )
        HomeStatsRefresher.firstRunInProcess = false

        HomeStatsRefresher.refreshDue(app, sessions)

        assertEquals("撞上一次就不该再替用户登别的站点", 1, logins.size)
        assertFalse(LoginType.LMS in logins)
    }

    @Test fun profileFailureRestsHomeRoundsButNotTheUser() = runBlocking {
        val logins = AtomicInteger()
        var failure: IOException = MfaRequiredException("hello")
        listOf(LoginType.JWXT, LoginType.YWTB).forEach { sessions.registerSites({ FakeSite(it.siteKey()) {} }) }
        sessions.registerSites({
            FakeSite("hello") {
                logins.incrementAndGet()
                throw failure
            }
        })
        val accounts = AccountManager(app, AccountStore(), {}, {}).also {
            it.sessionManager = sessions
            it.holder = Holder(sessions)
        }
        assertTrue(accounts.addAccount(account, "synthetic", AccountType.UNDERGRADUATE).isSuccess)

        suspend fun homeRound() {
            sessions.clearLoginFailure("hello") // 站点层 60 秒的冷却另算
            HelloProfileStore.ensure(app, accounts, silent = true, restAfterFailure = true)
        }
        repeat(2) { homeRound() }
        assertEquals("等短信验证不算失败，验证完下一轮就能取", 2, logins.getAndSet(0))

        failure = IOException("synthetic")
        repeat(3) { homeRound() }
        assertEquals(1, logins.get())

        sessions.clearLoginFailure("hello")
        HelloProfileStore.ensure(app, accounts)
        assertEquals("用户自己打开页面照常取", 2, logins.get())

        DataCache(app, account).put("hello_profile_failed_at", (System.currentTimeMillis() - HomeRefreshPolicy.FAILURE_RETRY_MS).toString())
        homeRound()
        assertEquals("歇够半小时再试", 3, logins.get())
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
        override suspend fun ensureCampusDetected() = Unit
        override fun consumeSwitchNotice(): String? = switchNotice.also { switchNotice = null }
    }
}
