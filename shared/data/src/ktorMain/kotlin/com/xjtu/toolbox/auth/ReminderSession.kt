// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnCodec
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.io.IOException
import kotlin.coroutines.CoroutineContext

/** 由 CAS、站点视图及隔离 WebVPN 客户端共用；一旦校验失败即永久终止。 */
internal class ReminderAccess(private val active: () -> Boolean) {
    private val stopped = MutableStateFlow(false)

    fun stop() { stopped.value = true }

    fun requireSite(type: LoginType) {
        when (type) {
            LoginType.JWAPP, LoginType.CAMPUS_CARD, LoginType.LIBRARY,
            LoginType.JWXT, LoginType.ATTENDANCE, LoginType.LMS -> Unit
            else -> throw IOException("后台提醒不支持该站点")
        }
    }

    fun checkActive() {
        val allowed = !stopped.value && try { active() } catch (_: SecureStoreUnavailable) { false }
        if (!allowed) {
            stop()
            throw AccountSwitchedException("")
        }
    }
}

/** 调度进程中禁止前台恢复、发布全局会话、挂载 MFA 宿主或写回凭据。 */
internal class ReminderSessions(
    private val vpn: WebVpnCodec? = CampusWebVpnCodec(::webVpnAesCfb128),
    private val store: AccountStore = AccountStore(),
    private val networkMode: () -> String = { SettingsStore().networkMode },
    private val allSites: () -> Boolean = { SettingsStore().allSitesViaWebVpn },
    private val clientFactory: () -> CasClient = { CasClient.create(hooks = academicCasClientHooks()) },
) {
    suspend fun <T> read(owner: String, enabled: () -> Boolean, block: suspend (CampusSession) -> T): T? {
        val context = currentCoroutineContext()
        context.ensureActive()
        if (owner.isBlank() || owner == DEMO_ACCOUNT_ID) return null
        val epoch = AccountContext.switchEpoch
        return try {
            val account = loadEligibleAccount(owner, enabled) ?: return null
            runGuardedSession(context, owner, epoch, account, enabled, block)
        } catch (_: SecureStoreUnavailable) {
            context.ensureActive()
            null
        } catch (_: IOException) {
            context.ensureActive()
            null
        }
    }

    private fun loadEligibleAccount(owner: String, enabled: () -> Boolean): Account? {
        if (!enabled() || store.activeAccountId() != owner || !enabled()) return null
        val account = store.activeAccount() ?: return null
        if (account.accountId != owner || account.password.isBlank()) return null
        return account.takeIf { CasGate.blockedReason(owner to it.password) == null }
    }

    private suspend fun <T> runGuardedSession(
        context: CoroutineContext,
        owner: String,
        epoch: Long,
        account: Account,
        enabled: () -> Boolean,
        block: suspend (CampusSession) -> T,
    ): T {
        val mode = networkMode()
        val all = allSites()
        val access = ReminderAccess {
            context.ensureActive()
            // 扩展进程拥有独立 AccountContext；持久化账号含激活时刷新的 lastUsedAt，切走再切回也会丢弃旧结果。
            enabled() && epoch == AccountContext.switchEpoch && store.activeAccountId() == owner &&
                store.activeAccount() == account
        }
        access.checkActive()
        val session = createGuardedSession(account, access, mode, all)
        return try {
            session.inSession { block(session) }.also { access.checkActive() }
        } finally {
            access.stop()
            session.close()
        }
    }

    private fun createGuardedSession(
        account: Account,
        access: ReminderAccess,
        mode: String,
        all: Boolean,
    ): CampusSession {
        val client = clientFactory().guardedBy(access)
        return try {
            CampusSession(
                account, MfaCoordinator(), client,
                classroomClientFactory = { viaVpn, jar ->
                    CasClient.create(jar, isolatedOrigins = ClassroomOrigins(if (viaVpn) checkNotNull(vpn) else null))
                        .guardedBy(access)
                },
                gatewayCodec = vpn,
                allSitesViaWebVpn = all,
                networkMode = { mode },
            )
        } catch (failure: Throwable) {
            client.close()
            throw failure
        }
    }
}

internal suspend fun <T> withReminderSession(
    owner: String,
    enabled: () -> Boolean,
    block: suspend (CampusSession) -> T,
): T? = ReminderSessions().read(owner, enabled, block)
