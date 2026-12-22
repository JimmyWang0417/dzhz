package com.xjtu.toolbox.account

import com.xjtu.toolbox.agent.SecureAgentConfig
import com.xjtu.toolbox.card.*
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.dzpz.TranscriptApiCore
import com.xjtu.toolbox.dzpz.TranscriptSource
import com.xjtu.toolbox.inbox.InboxSource
import com.xjtu.toolbox.inbox.SchoolInboxSource
import com.xjtu.toolbox.inbox.SchoolInboxTransport
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.schedule.AppSchoolCourseSourceCore
import com.xjtu.toolbox.schedule.SchoolCourseApiCore
import com.xjtu.toolbox.schedule.JwxtTransport
import com.xjtu.toolbox.schedule.JwxtScheduleCore
import com.xjtu.toolbox.schedule.SchoolCourseSource
import com.xjtu.toolbox.settings.SettingsStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The UI only sees committed identities. The pending account and its cookies stay private. */
internal class AccountSnapshot(
    val active: Account? = null,
    val accounts: List<Account> = emptyList(),
    val epoch: Long = AccountContext.switchEpoch,
    val ready: Boolean = false,
    val unavailable: Boolean = false,
)

internal class KtorAccounts(
    private val store: AccountStore = AccountStore(),
    private val clearBrowser: () -> Unit,
    private val clearMemory: () -> Unit,
    private val deleteData: suspend (String) -> Unit,
    private val vpn: com.xjtu.toolbox.webvpn.WebVpnCodec? = null,
    private val networkMode: () -> String = { SettingsStore().networkMode },
    private val allSitesViaWebVpn: () -> Boolean = { SettingsStore().allSitesViaWebVpn },
    private val hasAgentConfig: (String) -> Boolean = SecureAgentConfig()::contains,
    private val clearAgentConfig: (String) -> Unit = SecureAgentConfig()::clear,
    private val onOwnerChanged: () -> Unit = {},
    private val clientFactory: () -> CasClient = { CasClient.create() },
) : AccountsController {
    val mfa = MfaCoordinator()
    private val updates = MutableStateFlow(AccountSnapshot())
    val state = updates.asStateFlow()
    private val lock = Mutex()
    private var session: CampusSession? = null
    private val committed = MutableStateFlow<CampusSession?>(null)

    // Invalidate subscribers as soon as the live session closes, before the next
    // account snapshot is committed. Never publish a pending identity.
    private val visibleEpoch = MutableStateFlow<Long?>(null)
    val committedEpoch = visibleEpoch.asStateFlow()

    private val siteLogins = SiteLoginTasks<SiteLoginGateResult>(
        CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    fun ownsSession(epoch: Long, accountId: String): Boolean =
        committedEpoch.value == epoch && AccountContext.switchEpoch == epoch &&
            committed.value?.account?.accountId == accountId && AccountContext.activeAccountId == accountId &&
            !state.value.unavailable

    fun browserUsesGateway(epoch: Long, accountId: String?, site: LoginType): Boolean {
        val owner = committed.value ?: return false
        return accountId != null && ownsSession(epoch, accountId) &&
            owner.account.accountId == accountId && owner.browserUsesGateway(site)
    }

    fun profileFor(epoch: Long, accountId: String) = committed.value?.takeIf {
        it.account.accountId == accountId && ownsSession(epoch, accountId)
    }?.cachedHello

    fun canRefreshSilently(epoch: Long, accountId: String): Boolean {
        val owner = committed.value ?: return false
        return ownsSession(epoch, accountId) && owner.account.accountId == accountId &&
            CasGate.blockedReason(accountId to owner.account.password) == null
    }

    internal fun paymentCode(epoch: Long, interactive: Boolean): com.xjtu.toolbox.pay.PaymentCodeSource =
        com.xjtu.toolbox.pay.PaymentCodeApiCore(
            authenticated = { isSiteReady(epoch, LoginType.CAMPUS_CARD) },
            send = { endpoint, json ->
                withAccount(epoch) { it.requestPayment(endpoint, json, interactive) }
            },
        )

    fun readySites(epoch: Long, accountId: String) =
        committed.value?.takeIf { it.account.accountId == accountId && ownsSession(epoch, accountId) }?.readySites

    fun recentlyValidated(epoch: Long, type: LoginType): Boolean =
        committedEpoch.value == epoch && committed.value?.recentlyValidated(type) == true

    fun isSiteReady(epoch: Long, type: LoginType): Boolean =
        committedEpoch.value == epoch && committed.value?.isSiteReady(type) == true

    fun siteLogin(epoch: Long, accountId: String, type: LoginType): Deferred<SiteLoginGateResult> =
        siteLogins.start(type, { accountId }, { epoch }, { mfa.awaitingMfaInput }, { SiteLoginGateResult(it) }) { id, generation ->
            try {
                withAccount(generation) { owner ->
                    if (owner.account.accountId != id) throw AccountSwitchedException("")
                    owner.loginSite(type)
                }
                SiteLoginGateResult(null)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: AccountSwitchedException) {
                SiteLoginGateResult("账号已切换")
            } catch (e: Exception) {
                SiteLoginGateResult(
                    com.xjtu.toolbox.error.FriendlyError.of(e, "连接${type.label}"),
                    (e as? LoginCooldownException)?.retryAfterSeconds ?: 0L,
                )
            }
        }

    private fun closeSession() {
        visibleEpoch.value = null
        siteLogins.clear { committed.value = null }
        val previous = session
        session = null
        previous?.close()
    }

    private val identityGuard = Any()
    internal fun <T> withIdentityLock(block: () -> T): T = synchronizedBlock(identityGuard, block)

    private fun detach() {
        closeSession()
        withIdentityLock { AccountContext.advanceSwitchEpoch() }
        clearMemory()
    }

    private fun newSession(
        account: Account,
        mode: String = networkMode(),
        allSites: Boolean = allSitesViaWebVpn(),
    ) = CampusSession(
        account, mfa, clientFactory(),
        textbookClientFactory = { viaVpn ->
            CasClient.create(isolatedOrigins = TextbookOrigins(if (viaVpn) checkNotNull(vpn) else null))
        },
        venueClientFactory = { CasClient.create(isolatedOrigins = VenueOrigins(checkNotNull(vpn))) },
        classroomClientFactory = { viaVpn ->
            CasClient.create(isolatedOrigins = ClassroomOrigins(if (viaVpn) checkNotNull(vpn) else null))
        },
        gatewayCodec = vpn,
        allSitesViaWebVpn = allSites,
        networkMode = { mode },
    )

    /** Rebind the committed account under the same lock used by account transitions. */
    suspend fun applyNetworkMode() = change {
        val previous = liveSession() ?: return@change
        val mode = networkMode()
        val allSites = allSitesViaWebVpn()
        if (previous.usesNetworkMode(mode, allSites)) return@change
        val replacement = newSession(previous.account, mode, allSites)
        replacement.applyIdentityType(AccountContext.activeAccountType)
        detach()
        session = replacement
    }

    internal fun existingAccountData(accountId: String): Set<String> =
        if (hasAgentConfig(accountId)) setOf("secure") else emptySet()

    private val host = object : IsolatedAccountVerificationHost {
        private var pending: CampusSession? = null

        override val loadedAccountId get() = session?.account?.accountId
        override fun clearInMemorySessionState() = detach()
        override fun clearWebStorage() = clearBrowser()
        override fun reconfigureForAccount(suffix: String) = Unit // No disk-backed cookie jars.
        override fun reconfigureForAnonymous() { AccountContext.activeAccountType = AccountType.UNDERGRADUATE }
        override fun loadIdentityFromAccount(account: Account) {
            if (session?.account?.accountId != account.accountId) {
                closeSession()
                session = newSession(account)
            }
        }
        override fun clearCurrentAuth() = closeSession()
        override fun updateActivePassword(accountId: String, newPassword: String) {
            val previous = checkNotNull(session).account
            check(previous.accountId == accountId)
            detach()
            session = newSession(previous.copy(password = newPassword))
        }
        override suspend fun verifyAccount(account: Account): AccountVerification {
            CasGate.forgetRejected(account.accountId)
            // Like APK account management, adding an account requires both JWXT and YWTB.
            return newSession(account).also { pending = it }.verify(includeYwtb = true)
        }
        override fun adoptPreparedAccount() {
            session = checkNotNull(pending)
            pending = null
        }
        override fun discardPreparedAccount() {
            val discarded = pending
            pending = null
            discarded?.close()
        }

        override suspend fun existingAccountData(accountId: String) =
            this@KtorAccounts.existingAccountData(accountId)
        override suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean, keep: Set<String>) {
            if (!cookiesOnly) {
                val savedIds = runCatching { store.list().map { it.accountId } }.getOrNull()
                AccountPreferences.clearSavedData(accountId, keep, savedIds)
                deleteData(accountId)
            }
        }
    }
    private val transactions = AccountTransactions(store, host)

    private fun Account.redacted() = copy(password = "", rsaPublicKey = null, fpVisitorId = null)

    private fun liveSession() = session?.takeIf { it.account.accountId == AccountContext.activeAccountId }

    private fun publish() {
        val rows = store.list().map { it.redacted() }
        val current = liveSession()
        val active = rows.firstOrNull { it.accountId == current?.account?.accountId }
        // Initial restoration and a fresh session for the same account retain scheduled work.
        val previous = updates.value
        if (previous.ready && !previous.unavailable && previous.active?.accountId != active?.accountId) {
            onOwnerChanged()
        }
        committed.value = current.takeIf { active != null }
        visibleEpoch.value = active?.let { AccountContext.switchEpoch }
        updates.value = AccountSnapshot(active, rows, ready = true)
    }

    private fun publishUnavailable() {
        visibleEpoch.value = null
        val current = liveSession()
        committed.value = current
        updates.value = AccountSnapshot(current?.account?.redacted(), state.value.accounts, ready = true, unavailable = true)
    }

    private suspend fun <T> change(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            var operationFailure: Throwable? = null
            try {
                if (!state.value.ready || state.value.unavailable) transactions.restoreActive()
                block()
            } catch (failure: Throwable) {
                operationFailure = failure
                throw failure
            } finally {
                if (operationFailure is SecureStoreUnavailable) {
                    publishUnavailable()
                } else {
                    try {
                        publish()
                    } catch (failure: SecureStoreUnavailable) {
                        publishUnavailable()
                        if (operationFailure == null) throw failure
                        operationFailure.addSuppressed(failure)
                    }
                }
            }
        }
    }

    suspend fun restore() {
        try {
            change {}
        } catch (_: SecureStoreUnavailable) {
            // The shared screen exposes an explicit retry. Never replace the vault with an empty table.
        }
    }

    override fun accountList(): List<Account> = state.value.accounts

    suspend fun loginFromProfile(user: String, password: String, type: AccountType) = change {
        val id = user.trim()
        val saved = store.get(id)
        val accountType = saved?.accountType ?: type
        var pending: CampusSession? = null
        transactions.loginFromProfile(id, password, accountType,
            verify = {
                CasGate.forgetRejected(id)
                val candidate = (saved ?: Account(id, accountType = accountType)).copy(password = password)
                newSession(candidate).also { pending = it }.verify(includeYwtb = false)
            },
            adoptAnonymousSession = {
                detach()
                session = pending
                pending = null
            },
            discardPreparedCredentials = { pending?.close() },
            onCommitted = {
                pending?.let { verified ->
                    detach()
                    session = verified
                }
            },
        )
    }

    override suspend fun switchTo(accountId: String) = change { transactions.switchTo(accountId) }
    override suspend fun addAccount(username: String, password: String, accountType: AccountType) =
        change { transactions.addAccount(username, password, accountType) }
    override suspend fun updatePassword(accountId: String, newPassword: String) =
        change { transactions.updatePassword(accountId, newPassword) { CasGate.forgetRejected(accountId) } }
    override suspend fun removeAccount(accountId: String, deleteCache: Boolean) = change {
        val target = store.getForWrite(accountId) ?: return@change false
        // Drain pending writes and deny new ones until the transaction publishes its result.
        withIdentityLock {
            if (committed.value?.account?.accountId == target.accountId) visibleEpoch.value = null
        }
        // Secrets never follow the ordinary cache retention choice. If the vault is
        // unavailable, the account must still exist so the user can retry removal.
        // Even an unpublished write may have left chunks outside the live inventory.
        clearAgentConfig(target.accountId)
        transactions.removeAccount(target.accountId, deleteCache)
    }
    suspend fun logout() = change { transactions.logoutCurrent() }

    // The profile refresh is optional. Never hold the account transaction lock during network I/O.
    suspend fun refreshProfile(epoch: Long) {
        val owner = committed.value ?: return
        if (epoch != AccountContext.switchEpoch || state.value.unavailable) return
        val info = try {
            owner.fetchProfile()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return
        }
        change {
            if (committed.value !== owner || epoch != AccountContext.switchEpoch) return@change
            val type = AccountType.fromIdentityName(info.identityTypeName)
            val current = store.get(owner.account.accountId) ?: return@change
            val updated = current.copy(
                accountType = type ?: current.accountType,
                nickname = current.nickname?.takeIf { it.isNotBlank() } ?: info.userName.takeIf { it.isNotBlank() },
            )
            if (current != updated) store.update(current.accountId) { updated } ?: return@change
            owner.applyIdentityType(updated.accountType)
            AccountContext.activeAccountType = updated.accountType
        }
    }

    fun transcript(epoch: Long): TranscriptSource = TranscriptApiCore(
        getUserId = { withAccount(epoch) { it.transcriptUserId() } },
        exchange = { request -> withAccount(epoch) { it.requestTranscript(request) } },
    )

    internal suspend fun prepareLmsBrowserSso(epoch: Long, accountId: String) = withAccount(epoch) { owner ->
        if (!ownsSession(epoch, accountId) || owner.account.accountId != accountId) {
            throw AccountSwitchedException("")
        }
        owner.prepareLmsBrowserSso()
        if (!ownsSession(epoch, accountId)) throw AccountSwitchedException("")
    }

    fun checkins(epoch: Long, interactive: Boolean) = com.xjtu.toolbox.iclassface.AppIclassfaceSource(
        com.xjtu.toolbox.auth.IclassfaceSite { request ->
            withAccount(epoch) { it.checkinRecords(request, interactive) }
        },
    )

    fun campusCard(epoch: Long, store: CampusCardStore, interactive: Boolean = true): CampusCardSource =
        AppCampusCardSourceCore(
            CampusCardApiCore { url -> withAccount(epoch) { it.readCard(url, interactive) } }, store,
        )

    private fun teachingTransport(epoch: Long, interactive: Boolean) = JwxtTransport { url, form, headers ->
        withAccount(epoch) { it.requestJwxt(CasRequest(url, headers, form), interactive) }
    }

    internal suspend fun fetchSchedule(
        epoch: Long, source: com.xjtu.toolbox.schedule.JwxtScheduleSource, term: String,
        userInitiated: Boolean, isCurrent: () -> Boolean,
    ) = withAccount(epoch) { owner ->
        val alternatives = object : com.xjtu.toolbox.schedule.AlternateSchedules {
            override suspend fun attendance(userInitiated: Boolean) = owner.portalSchedule(userInitiated)
            override suspend fun classroom(term: String, userInitiated: Boolean) =
                owner.classroomSchedule(term, userInitiated)
        }
        com.xjtu.toolbox.schedule.MobileScheduleRouter.fetch(source, term, alternatives, userInitiated, isCurrent)
    }

    fun schoolCourses(epoch: Long, interactive: Boolean = true): SchoolCourseSource =
        AppSchoolCourseSourceCore(SchoolCourseApiCore(teachingTransport(epoch, interactive).courses()))

    fun timetable(epoch: Long, interactive: Boolean) =
        JwxtScheduleCore(teachingTransport(epoch, interactive))

    fun schoolInbox(
        epoch: Long, accountId: String?, silent: Boolean,
        requeryLibraryBooking: (suspend () -> Unit)? = null,
    ): InboxSource {
        fun checkOwner() {
            if (visibleEpoch.value != epoch || AccountContext.switchEpoch != epoch ||
                AccountContext.activeAccountId != accountId || committed.value?.account?.accountId != accountId
            ) throw AccountSwitchedException("")
        }
        return SchoolInboxSource(
            connect = { account, interactive ->
                if (accountId == null || account != accountId) null else withAccount(epoch) { owner ->
                    checkOwner()
                    owner.loginSite(LoginType.YWTB, interactive)
                    SchoolInboxTransport { endpoint ->
                        withAccount(epoch) { live ->
                            checkOwner()
                            if (live !== owner) throw AccountSwitchedException("")
                            live.readSchoolInbox(endpoint, interactive)
                        }
                    }
                }
            },
            dispatcher = Dispatchers.IO,
            requeryLibraryBooking = requeryLibraryBooking?.takeIf { !silent && accountId != null }?.let { query ->
                suspend { checkOwner(); query() }
            },
            silent = silent,
            publishIfCurrent = { publish ->
                withIdentityLock {
                    checkOwner()
                    publish()
                }
            },
        )
    }

    internal fun qrTransport(epoch: Long, accountId: String) =
        com.xjtu.toolbox.qrlogin.CasQrLogin.Transport { call ->
            withAccount(epoch) { owner ->
                if (!ownsSession(epoch, accountId)) throw AccountSwitchedException("")
                val result = owner.qrCall(call)
                if (!ownsSession(epoch, accountId)) throw AccountSwitchedException("")
                result
            }
        }

    internal suspend fun <T> withAccount(epoch: Long, call: suspend (CampusSession) -> T): T {
        val caller = currentCoroutineContext()
        val owner = committed.value
        fun ensureCurrent() {
            caller.ensureActive()
            if (AccountContext.switchEpoch != epoch || committed.value !== owner) throw AccountSwitchedException("")
        }
        ensureCurrent()
        try {
            return call(owner ?: throw AuthExpiredException())
        } finally {
            ensureCurrent()
        }
    }
}
