package com.xjtu.toolbox.auth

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

/** Shared by CAS, its site views and isolated WebVPN clients. A failed check is terminal. */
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

/** No foreground restore, session publication, MFA host or credential writes in scheduler processes. */
internal class ReminderSessions(
    private val vpn: WebVpnCodec? = CampusWebVpnCodec(::webVpnAesCfb128),
    private val store: AccountStore = AccountStore(),
    private val networkMode: () -> String = { SettingsStore().networkMode },
    private val allSites: () -> Boolean = { SettingsStore().allSitesViaWebVpn },
    private val clientFactory: () -> CasClient = { CasClient.create() },
) {
    suspend fun <T> read(owner: String, enabled: () -> Boolean, block: suspend (CampusSession) -> T): T? {
        val context = currentCoroutineContext()
        context.ensureActive()
        if (owner.isBlank() || owner == DEMO_ACCOUNT_ID) return null
        val epoch = AccountContext.switchEpoch
        return try {
            if (!enabled() || store.activeAccountId() != owner || !enabled()) return null
            val account = store.activeAccount() ?: return null
            if (account.accountId != owner || account.password.isBlank() ||
                CasGate.blockedReason(owner to account.password) != null) return null
            val mode = networkMode()
            val all = allSites()
            val access = ReminderAccess {
                context.ensureActive()
                // The extension has its own AccountContext. The persisted account includes lastUsedAt,
                // refreshed on reactivation, so a switch away and back also drops an old result.
                enabled() && epoch == AccountContext.switchEpoch && store.activeAccountId() == owner &&
                    store.activeAccount() == account
            }
            access.checkActive()
            val client = clientFactory().guardedBy(access)
            val session = try {
                CampusSession(
                    account, MfaCoordinator(), client,
                    classroomClientFactory = { viaVpn ->
                        CasClient.create(isolatedOrigins = ClassroomOrigins(if (viaVpn) checkNotNull(vpn) else null))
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
            try {
                session.inSession { block(session) }.also { access.checkActive() }
            } finally {
                access.stop()
                session.close()
            }
        } catch (_: SecureStoreUnavailable) {
            context.ensureActive()
            null
        } catch (_: IOException) {
            context.ensureActive()
            null
        }
    }
}

internal suspend fun <T> withReminderSession(
    owner: String,
    enabled: () -> Boolean,
    block: suspend (CampusSession) -> T,
): T? = ReminderSessions().read(owner, enabled, block)
