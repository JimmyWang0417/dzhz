package com.xjtu.toolbox.notification

import com.xjtu.toolbox.auth.CampusCardSession
import com.xjtu.toolbox.auth.AttendanceSession
import com.xjtu.toolbox.auth.LmsSession
import com.xjtu.toolbox.auth.LibrarySession
import com.xjtu.toolbox.auth.JwappSession
import com.xjtu.toolbox.auth.JwxtSession
import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.freshRsaPublicKey
import com.xjtu.toolbox.auth.AccessMode
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.CampusProbe
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.settings.SettingsStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock


/**
 * 后台提醒任务用的会话入口。
 *
 * App 进程还活着时直接复用前台那一份 [SessionManager.active]；进程已经被系统回收时，
 * 按当前激活账号现建一个——这正是"关掉 App 也能收到提醒"要的东西。
 *
 * 建出来的这一份只在本进程内缓存，不去动前台的任何状态：后台任务不负责切账号，
 * 也不弹 MFA（一律 `silent = true`，撞上短信验证直接放弃这一轮）。
 */
internal object HeadlessSessions {

    private val lock = Mutex()

    @Volatile
    private var headless: SessionManager? = null

    @Volatile
    private var headlessAccountId: String? = null

    /**
     * 拿一个已登录的站点。没有账号、需要短信验证、密码已失效时返回 null：这些情况重试也没用，
     * 还会再提交一次密码，调用方应当直接结束这一轮。网络等临时故障照常抛出，由调用方决定重试。
     *
     * 不收 `Context` 的理由见 [manager]（账号表不再要宿主句柄）。
     */
    suspend fun site(type: LoginType): SiteSession? {
        return ready()?.silentSite(type)
    }

    /** 同 [manager]，并按当前网络选好直连还是 WebVPN。要连着用几个站点时拿它。 */
    suspend fun ready(): SessionManager? {
        val manager = manager() ?: return null
        if (manager !== SessionManager.active) pickAccessMode(manager)
        return manager
    }

    /** 后台临时会话。 */
    suspend fun manager(): SessionManager? {
        if (com.xjtu.toolbox.dev.DemoOptions.isActive()) return null
        SessionManager.active?.let { return it }

        val account = AccountStore().activeAccount() ?: return null
        if (account.password.isBlank()) return null

        lock.withLock {
            if (com.xjtu.toolbox.dev.DemoOptions.isActive()) return null
            // 锁内再看一次：前台可能刚刚起来了，那就用它的。
            SessionManager.active?.let { return it }
            headless?.takeIf { headlessAccountId == account.accountId }?.let { return it }

            val manager = SessionManager()
            manager.setAllSitesViaWebVpn(SettingsStore().allSitesViaWebVpn)
            // 与前台那份同一个钩子：真换了账号就丢掉一网通办令牌（见 AppLoginState 里的同名赋值）。
            CampusProbe.attach(manager)
            with(manager) {
                registerSites(
                    ::JwxtSession,
                    ::JwappSession,
                    ::LibrarySession,
                    ::LmsSession,
                    ::AttendanceSession,
                    ::CampusCardSession,
                )
            }
            manager.reconfigureForAccount(AccountContext.suffixFor(account.accountId))
            manager.setCredentials(account.accountId, account.password)
            manager.accountType = if (account.accountType == AccountType.POSTGRADUATE) {
                XJTULogin.AccountType.POSTGRADUATE
            } else {
                XJTULogin.AccountType.UNDERGRADUATE
            }
            manager.fpVisitorId = account.fpVisitorId
            manager.cachedRsaKey = account.freshRsaPublicKey(System.currentTimeMillis())
            AccountContext.activeAccountId = account.accountId
            // 后台临时会话也算「当前账号」：路由表（:core 的 nav/AppRoute）读这个身份
            AccountContext.activeAccountType = account.accountType

            headless = manager
            headlessAccountId = account.accountId
            return manager
        }
    }

    /**
     * 后台现建的会话也要分校内外：图书馆这类只在校内网可达的站点，人在路上用流量时只能走 WebVPN。
     * 每轮都重判一次，两次后台任务之间可能换过网。判不出来（没网）就别动，按上次的走。
     */
    private suspend fun pickAccessMode(manager: SessionManager) {
        // 两轮后台任务之间用户可能改过设置
        manager.setAllSitesViaWebVpn(SettingsStore().allSitesViaWebVpn)
        val onCampus = when (SettingsStore().networkMode) {
            SettingsStore.NETWORK_DIRECT -> true
            SettingsStore.NETWORK_VPN -> false
            else -> CampusProbe.detect(CampusProbe.ywtbToken).takeUnless { it.offline }?.onCampus ?: return
        }
        manager.onNetworkChanged(if (onCampus) AccessMode.NORMAL else AccessMode.WEBVPN)
    }
    /** 有没有可用于后台自动登录的账号。没有就别排后台任务，省得空转（不收 `Context` 的理由见 [manager]）。 */
    fun hasAccount(): Boolean =
        AccountStore().activeAccount()?.password?.isNotBlank() == true
}
