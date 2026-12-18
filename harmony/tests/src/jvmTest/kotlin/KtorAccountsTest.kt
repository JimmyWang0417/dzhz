package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.inbox.*
import com.xjtu.toolbox.qrlogin.CasQrLogin
import com.xjtu.toolbox.attendance.attendance
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.ss.SsActivitySite
import io.ktor.http.content.OutgoingContent
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import com.xjtu.toolbox.platform.keyValueStore
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.*
import kotlinx.coroutines.*

/** The real controller, transaction layer, CAS and vault schema with only the OS and server replaced. */
class KtorAccountsTest {
    private val original = AccountContext.activeAccountId
    private val originalType = AccountContext.activeAccountType
    private val originalEpoch = AccountContext.switchEpoch
    private val vault = SyntheticAccountVault()
    private val store = AccountStore { vault }
    private val erased = mutableListOf<String>()
    private var browserResets = 0
    private var memoryResets = 0
    private var calls = 0
    private val activityCalls = mutableListOf<Pair<String, String>>()
    private var expireActivity: String? = null
    private var rejectLanding = false
    private var landings = 0
    private var userInfo = """{"data":{"attributes":{"identityTypeName":"硕士研究生","userName":"synthetic"}}}"""
    private var ywtbChecks = 0
    private var rejectYwtb = false
    private var handleRequest: suspend () -> Unit = {}
    private var afterErase: () -> Unit = {}
    private val accounts = KtorAccounts(store, { browserResets++ }, { memoryResets++ }, {
        erased.add(it)
        afterErase()
    }) {
        CasClient.create(engine = MockEngine { req ->
            calls++
            when {
                req.url.encodedPath.startsWith("/cas/qr/") -> {
                    assertEquals(HttpMethod.Get, req.method, "stale confirmation reached the server")
                    respond("ready")
                }
                req.url.host == SsLogin.HOST -> {
                    val action = req.url.encodedPath.substringAfterLast('/')
                    when (action) {
                        "index.do" -> respond("landing")
                        "getSelRoleConfig.do", "getMenuInfo.do" -> respond("""{"code":"0"}""")
                        "fixture.png" -> respond(byteArrayOf(1, 2), headers = headersOf(HttpHeaders.ContentType, "image/png"))
                        else -> {
                            assertEquals(HttpMethod.Post, req.method)
                            assertEquals(SsLogin.APP_INDEX, req.headers["Referer"])
                            val body = assertIs<OutgoingContent.ByteArrayContent>(req.body).bytes().decodeToString()
                            val fields = parseQueryString(body)
                            assertEquals(setOf("data"), fields.names())
                            activityCalls += action to requireNotNull(fields["data"])
                            if (expireActivity == action) {
                                expireActivity = null
                                respond("", HttpStatusCode.Unauthorized)
                            } else respond("""{"code":"0","data":[{"HDDM":"test","HDMC":"Fixture"}]}""")
                        }
                    }
                }
                req.url.toString() == com.xjtu.toolbox.ywtb.YwtbProfile.URL -> {
                    assertTrue(req.headers["x-id-token"] == "fixture")
                    assertEquals("PC", req.headers["x-device-info"])
                    respond(userInfo)
                }
                req.url.toString() == fixtureRequest -> {
                    handleRequest()
                    respond("fixture", HttpStatusCode.OK)
                }
                req.url.parameters["service"]?.startsWith("https://ywtb.xjtu.edu.cn/") == true -> {
                    ywtbChecks++
                    if (rejectYwtb) respond("fixture", HttpStatusCode.ServiceUnavailable)
                    else respondRedirect("https://ywtb.xjtu.edu.cn/?ticket=fixture.eyJpZFRva2VuIjoiZml4dHVyZSJ9")
                }
                req.url.host == "ywtb.xjtu.edu.cn" -> respond("fixture", HttpStatusCode.OK)
                req.url.parameters["ticket"] == "synthetic" -> {
                    landings++
                    assertEquals(HttpMethod.Get, req.method)
                    respond("fixture", if (rejectLanding) HttpStatusCode.NotFound else HttpStatusCode.OK)
                }
                req.url.toString() == XJTULogin.JWXT_URL -> respondRedirect("https://login.xjtu.edu.cn/cas/login?service=fixture")
                req.url.encodedPath == "/cas/jwt/publicKey" -> respond(publicKey)
                req.url.encodedPath == "/cas/login" && req.method == HttpMethod.Get ->
                    respond("""<input name="execution" value="fixture"><script>mfaEnabled=false</script>""")
                req.url.encodedPath == "/cas/login" && req.method == HttpMethod.Post ->
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, XJTULogin.JWXT_URL + "?ticket=synthetic"))
                else -> error("Unexpected fixture request")
            }
        })
    }

    @BeforeTest fun setup() { AccountContext.activeAccountId = null }
    @AfterTest fun cleanup() {
        AccountContext.activeAccountId = original
        AccountContext.activeAccountType = originalType
        AccountContext.switchEpoch = originalEpoch
    }

    @Test fun qrConfirmationCannotFollowAccountChangesOrAReopenedSession() = runBlocking {
        loginFirst()
        val epoch = accounts.state.value.epoch
        val link = "https://login.xjtu.edu.cn/cas/qr/scan/fixture"
        val originalCalls = calls
        assertIs<CasQrLogin.Result.Failed>(CasQrLogin.markScanned(accounts.qrTransport(epoch, secondId), link))
        assertEquals(originalCalls, calls)
        val pending = assertIs<CasQrLogin.Result.Scanned>(
            CasQrLogin.markScanned(accounts.qrTransport(epoch, firstId), link),
        )
        accounts.logout()
        accounts.switchTo(firstId)
        val before = calls
        assertIs<CasQrLogin.Result.Failed>(pending.confirm())
        assertEquals(before, calls)
    }

    @Test fun profileRefreshUsesTheSharedIdentityAndCannotOverwriteItWithUnknownOrStaleData() = runBlocking {
        loginFirst()
        val epoch = accounts.state.value.epoch
        accounts.refreshProfile(epoch)
        assertEquals(AccountType.POSTGRADUATE, accounts.state.value.active?.accountType)
        assertTrue(store.activeAccount()?.nickname == "synthetic")
        assertEquals(AccountType.POSTGRADUATE, AccountContext.activeAccountType)
        userInfo = """{"data":{"attributes":{"identityTypeName":"未知"}}}"""
        accounts.refreshProfile(epoch)
        assertEquals(AccountType.POSTGRADUATE, store.activeAccount()?.accountType)
        assertTrue(store.activeAccount()?.nickname == "synthetic")
        accounts.logout()
        val before = calls
        accounts.refreshProfile(epoch)
        assertEquals(before, calls)
        assertNull(store.activeAccount())
    }

    @Test fun profileCacheIsBoundToAccountAndLocalNicknameSurvivesRefresh() = runBlocking {
        loginFirst()
        val epoch = accounts.state.value.epoch
        assertNotNull(accounts.profileFor(epoch, firstId))
        assertNull(accounts.profileFor(epoch, secondId))
        assertNull(accounts.profileFor(epoch + 1, firstId))
        store.update(firstId) { it.copy(nickname = "local nickname") }
        accounts.refreshProfile(epoch)
        assertEquals("local nickname", accounts.state.value.active?.nickname)
        accounts.logout()
        assertNull(accounts.profileFor(epoch, firstId))
    }

    @Test fun activityWritesUseOnlyExplicitFieldsAndNeverRunAfterSignOut() = runBlocking {
        loginFirst()
        val api = SsActivityApi(SsActivitySite(accounts, accounts.state.value.epoch))
        expireActivity = "getActivityList.do"
        assertEquals("test", api.list().single().id)
        assertEquals(2, activityCalls.size)
        activityCalls.clear()
        api.apply("test")
        api.cancel("test")
        api.signIn("test", " 123456 ")
        assertEquals(listOf("checkCurUserApply.do", "saveActivityApply.do", "cancelBm.do", "saveCcQdqt.do"),
            activityCalls.map { it.first })
        assertEquals("""{"HDDM":"test","YZM":"123456"}""", activityCalls.last().second)
        for (entry in activityCalls.dropLast(1)) assertEquals("""{"HDDM":"test"}""", entry.second)
        expireActivity = "saveCcQdqt.do"
        assertFailsWith<AuthExpiredException> { api.signIn("test", "111111") }
        assertEquals(5, activityCalls.size)
        expireActivity = "saveActivityApply.do"
        assertFailsWith<AuthExpiredException> { api.apply("test") }
        assertEquals(7, activityCalls.size)
        accounts.logout()
        val before = calls
        assertFailsWith<AccountSwitchedException> { api.signIn("test", "123456") }
        assertEquals(before, calls)
    }

    @Test fun activityCoversStayOnTheAuthenticatedHttpsOrigin() = runBlocking {
        loginFirst()
        val api = SsActivityApi(SsActivitySite(accounts, accounts.state.value.epoch))
        val before = calls
        assertNull(api.image("https://ss.xjtu.edu.cn.example.invalid/fixture.png"))
        assertNull(api.image("http://ss.xjtu.edu.cn/fixture.png"))
        assertNull(api.image("https://user@ss.xjtu.edu.cn/fixture.png"))
        assertEquals(before, calls)
        assertContentEquals(byteArrayOf(1, 2), api.image("https://ss.xjtu.edu.cn/fixture.png"))
    }

    @Test fun attendanceSourceCannotFetchAfterItsAccountLeaves() = runBlocking {
        accounts.restore()
        accounts.loginFromProfile("synthetic-a", "fixture-value", AccountType.UNDERGRADUATE)
        val owner = accounts.state.value
        val source = accounts.attendance(owner.epoch, requireNotNull(owner.active).accountId)
        accounts.logout()
        val before = calls
        assertFailsWith<AccountSwitchedException> { source.getTermList() }
        assertFailsWith<CancellationException> { source.getWaterRecords(null, "", "") }
        assertEquals(before, calls)
    }

    @Test fun mobileGateReusesVerifiedSiteAndRejectsDifferentOrStaleOwner() = runBlocking {
        accounts.restore()
        accounts.loginFromProfile("synthetic-a", "fixture-value", AccountType.UNDERGRADUATE)
        val epoch = accounts.state.value.epoch
        val before = calls
        assertTrue(accounts.isSiteReady(epoch, LoginType.JWXT))
        assertTrue(accounts.siteLogin(epoch, "synthetic-a", LoginType.JWXT).await().ok)
        assertFalse(accounts.siteLogin(epoch, "synthetic-b", LoginType.JWXT).await().ok)
        accounts.logout()
        assertFalse(accounts.isSiteReady(epoch, LoginType.JWXT))
        assertFalse(accounts.siteLogin(epoch, "synthetic-a", LoginType.JWXT).await().ok)
        assertEquals(before, calls)
    }

    @Test fun profileCommitsOnlyAfterCasAndLogoutKeepsTheRecord() = runBlocking {
        accounts.restore()
        assertEquals(0, calls)
        accounts.loginFromProfile("synthetic-a", "fixture-value", AccountType.UNDERGRADUATE)
        assertTrue(calls >= 5)
        assertEquals(0, ywtbChecks)
        assertTrue(store.activeAccount()?.password == "fixture-value")
        val identity = accounts.state.value
        assertTrue(identity.active?.accountId == "synthetic-a")
        assertEquals(identity.epoch, accounts.committedEpoch.value)
        assertTrue(identity.accounts.single().password.isEmpty())
        assertTrue(identity.active?.fpVisitorId == null)
        assertTrue(store.activeAccount()?.fpVisitorId?.length == 32)
        val before = calls
        accounts.restore()
        assertEquals(before, calls)
        assertEquals(identity.epoch, accounts.state.value.epoch)
        accounts.logout()
        assertNull(accounts.committedEpoch.value)
        assertNull(store.activeAccountId())
        assertEquals(1, accounts.accountList().size)
        assertTrue(erased.isEmpty())
        accounts.switchTo("synthetic-a")
        assertFailsWith<AccountSwitchedException> {
            accounts.request(identity.epoch, XJTULogin.JWXT_URL, null, false)
        }
        assertEquals(before, calls)
        assertTrue(accounts.removeAccount("synthetic-a", true))
        assertEquals(listOf("synthetic-a"), erased)
        assertTrue(accounts.accountList().isEmpty())
    }

    @Test fun anErrorPageAtTheRightHostCannotSaveCredentials() = runBlocking {
        rejectLanding = true
        val result = runCatching { accounts.loginFromProfile("fixture-b", "fixture", AccountType.UNDERGRADUATE) }
        assertEquals(1, landings)
        assertTrue(result.isFailure)
        assertTrue(store.isEmpty())
        assertNull(store.activeAccountId())
        assertTrue(accounts.state.value.active == null)
    }

    @Test fun lockedStoreRetriesWithoutInventingAnAnonymousAccountOrSendingRequests() = runBlocking {
        store.upsert(Account("fixture-c", "synthetic"), setActive = true)
        vault.locked = true
        accounts.restore()
        assertTrue(accounts.state.value.unavailable)
        assertNull(accounts.committedEpoch.value)
        assertEquals(0, calls)
        vault.locked = false
        accounts.restore()
        assertFalse(accounts.state.value.unavailable)
        assertTrue(accounts.state.value.active?.accountId == "fixture-c")
        assertEquals(0, calls)
        accounts.logout()
    }

    @Test fun profileReusesTheSavedTypeAndRestoresBeforeSubmitting() = runBlocking {
        val saved = Account("fixture-postgrad", "synthetic", AccountType.POSTGRADUATE)
        store.upsert(saved, setActive = true)
        vault.locked = true
        accounts.restore()
        assertFailsWith<SecureStoreUnavailable> {
            accounts.loginFromProfile("fixture-other", "synthetic", AccountType.UNDERGRADUATE)
        }
        assertTrue(accounts.state.value.unavailable)
        assertEquals(0, calls)

        vault.locked = false
        assertFailsWith<IllegalStateException> {
            accounts.loginFromProfile("fixture-other", "synthetic", AccountType.UNDERGRADUATE)
        }
        assertEquals(0, calls)
        assertEquals(saved.accountId, store.activeAccountId())
        assertEquals(saved.accountId, accounts.state.value.active?.accountId)
        accounts.loginFromProfile("  ${saved.accountId} ", "synthetic-new", AccountType.UNDERGRADUATE)
        assertEquals(AccountType.POSTGRADUATE, store.activeAccount()?.accountType)
        assertEquals(AccountType.POSTGRADUATE, accounts.state.value.active?.accountType)
        assertEquals(AccountType.POSTGRADUATE, AccountContext.activeAccountType)
    }

    @Test fun cacheRemovalErasesOnlyChosenCampusAccountAndPreservesOtherNamespaces() = runBlocking {
        val names = listOf("attendance_records_ug", "attendance_records_pg", "payment_code")
        val first = names.map { keyValueStore(it + AccountContext.suffixFor(firstId)) }
        val second = names.map { keyValueStore(it + AccountContext.suffixFor(secondId)) }
        val other = keyValueStore("community-fixture")
        val all = first + second + other
        try {
            loginFirst()
            all.forEach { it.putString("fixture", "sample") }
            accounts.logout()
            assertTrue(all.all { it.contains("fixture") })
            accounts.removeAccount(firstId, deleteCache = false)
            assertTrue(all.all { it.contains("fixture") })
            loginFirst()
            vault.rejectTableWrite = true
            assertFailsWith<SecureStoreUnavailable> { accounts.removeAccount(firstId, deleteCache = true) }
            vault.rejectTableWrite = false
            assertTrue(all.all { it.contains("fixture") })
            accounts.restore()
            accounts.removeAccount(firstId, deleteCache = true)
            assertTrue(first.none { it.contains("fixture") })
            assertTrue(second.all { it.contains("fixture") })
            assertTrue(other.contains("fixture"))
        } finally {
            all.forEach { it.remove("fixture") }
        }
    }

    @Test fun failedRemovalAndLogoutKeepTheAuthenticatedSessionUsableAfterRestore() = runBlocking {
        loginFirst()
        val epoch = accounts.state.value.epoch
        val resets = browserResets to memoryResets
        val before = calls
        vault.rejectTableWrite = true
        assertFailsWith<SecureStoreUnavailable> { accounts.removeAccount(firstId, deleteCache = true) }
        vault.rejectTableWrite = false
        assertTrue(erased.isEmpty())
        assertEquals(firstId, accounts.state.value.active?.accountId)
        assertTrue(accounts.state.value.unavailable)
        accounts.restore()
        assertFalse(accounts.state.value.unavailable)
        assertEquals(epoch, accounts.state.value.epoch)
        assertEquals("fixture", accounts.request(epoch, fixtureRequest, null, false))

        vault.rejectActivationRemoval = true
        assertFailsWith<SecureStoreUnavailable> { accounts.logout() }
        assertTrue(accounts.state.value.unavailable)
        assertEquals(firstId, AccountContext.activeAccountId)
        assertEquals(firstId, accounts.state.value.active?.accountId)
        assertEquals(firstId, store.activeAccountId())
        vault.rejectActivationRemoval = false
        accounts.restore()
        assertEquals(epoch, accounts.state.value.epoch)
        assertEquals(resets, browserResets to memoryResets)
        assertEquals("fixture", accounts.request(epoch, fixtureRequest, null, false))
        assertEquals(before + 2, calls)
    }

    @Test fun vaultLockAfterCommittedRemovalCannotRepublishTheDeletedSession() = runBlocking {
        loginFirst()
        val epoch = accounts.state.value.epoch
        afterErase = { vault.locked = true }
        assertFailsWith<SecureStoreUnavailable> { accounts.removeAccount(firstId, deleteCache = true) }
        assertTrue(accounts.state.value.unavailable)
        assertNull(accounts.state.value.active)
        assertNull(AccountContext.activeAccountId)
        assertEquals(listOf(firstId), erased)
        vault.locked = false
        accounts.restore()
        assertFalse(accounts.state.value.unavailable)
        assertNull(accounts.state.value.active)
        assertTrue(store.isEmpty())
        assertFailsWith<AccountSwitchedException> { accounts.request(epoch, fixtureRequest, null, false) }
        Unit
    }

    @Test fun addRequiresYwtbAndPreservesTheCurrentSessionOnVerificationOrWriteFailure() = runBlocking {
        loginFirst()
        val epoch = accounts.state.value.epoch
        val resets = browserResets to memoryResets
        rejectYwtb = true
        assertTrue(addSecond().isFailure)
        assertEquals(1, ywtbChecks)
        assertEquals(firstId, store.activeAccountId())
        assertNull(store.get(secondId))
        assertEquals(epoch, accounts.state.value.epoch)

        rejectYwtb = false
        vault.rejectActivationWrite = true
        assertFailsWith<SecureStoreUnavailable> { addSecond() }
        vault.rejectActivationWrite = false
        assertTrue(accounts.state.value.unavailable)
        assertEquals(firstId, store.activeAccountId())
        assertNull(store.get(secondId))
        accounts.restore()
        assertFalse(accounts.state.value.unavailable)
        assertEquals(epoch, accounts.state.value.epoch)
        assertEquals(resets, browserResets to memoryResets)
        val before = calls
        assertEquals("fixture", accounts.request(epoch, fixtureRequest, null, false))
        assertEquals(before + 1, calls)
        assertTrue(erased.isEmpty())

        addSecond().getOrThrow()
        assertEquals(3, ywtbChecks)
        assertEquals(secondId, store.activeAccountId())
        assertEquals(secondId, accounts.state.value.active?.accountId)
        assertEquals(epoch + 1, accounts.state.value.epoch)
        assertEquals(resets.first + 1 to resets.second + 1, browserResets to memoryResets)
        val after = calls
        assertEquals("fixture", accounts.request(accounts.state.value.epoch, fixtureRequest, null, false))
        assertEquals(after + 1, calls)
    }

    @Test fun successfulInactivePasswordUpdateClearsOnlyItsRejection() = runBlocking {
        store.upsert(Account(firstId), setActive = true)
        store.upsert(Account(secondId, "synthetic"))
        accounts.restore()
        val epoch = accounts.state.value.epoch
        val first = firstId to "synthetic"
        val second = secondId to "synthetic"
        CasGate.markRejected(first.first, first.second)
        CasGate.markRejected(second.first, second.second)
        try {
            vault.rejectTableWrite = true
            assertFailsWith<SecureStoreUnavailable> { accounts.updatePassword(second.first, second.second) }
            assertNotNull(CasGate.blockedReason(second))
            vault.rejectTableWrite = false
            accounts.updatePassword(second.first, second.second)
            assertNull(CasGate.blockedReason(second))
            assertNotNull(CasGate.blockedReason(first))
            assertEquals(epoch, accounts.state.value.epoch)
        } finally {
            CasGate.forgetRejected(first.first)
            CasGate.forgetRejected(second.first)
        }
    }

    @Test fun onlyManualRefreshWithSeatTodosCanRequeryTheCurrentLibraryAccount() = runBlocking {
        val seat = InboxItem(id = "library:seat", category = InboxCategories.LIBRARY, source = "图书馆", title = "待签到")
        val data = InboxData(todos = mapOf(InboxCategories.LIBRARY to listOf(seat)))
        var checks = 0
        accounts.schoolInbox(AccountContext.switchEpoch, null, false) { checks++ }.afterRefresh(data)
        loginFirst()
        val epoch = accounts.state.value.epoch
        val source = accounts.schoolInbox(epoch, firstId, false) { checks++ }
        source.afterRefresh(InboxData())
        accounts.schoolInbox(epoch, firstId, true) { checks++ }.afterRefresh(data)
        assertEquals(0, checks)
        source.afterRefresh(data)
        assertEquals(1, checks)
        accounts.logout()
        assertFailsWith<AccountSwitchedException> { source.afterRefresh(data) }
        assertEquals(1, checks)
    }

    @Test fun inboxCannotUseGuestOrAnotherAccountsSession() = runBlocking {
        accounts.schoolInbox(AccountContext.switchEpoch, null, silent = false).refresh(null)
        assertEquals(0, calls)
        loginFirst()
        val previous = accounts.schoolInbox(accounts.state.value.epoch, firstId, silent = false)
        val initial = calls
        previous.refresh(secondId)
        assertEquals(initial, calls)
        store.upsert(Account(secondId, "synthetic"))
        accounts.switchTo(secondId)
        val before = calls
        assertFailsWith<AccountSwitchedException> { previous.refresh(firstId) }
        assertFailsWith<AccountSwitchedException> { previous.refreshSchoolTodos(firstId) }
        assertEquals(before, calls)
    }

    @Test fun oldCourseSourceCannotInitializeOrQueryWithTheNextAccount() = runBlocking {
        loginFirst()
        val previous = accounts.schoolCourses(accounts.state.value.epoch)
        store.upsert(Account(secondId, "synthetic"))
        accounts.switchTo(secondId)
        val before = calls
        assertFailsWith<AccountSwitchedException> { previous.terms() }
        assertEquals(before, calls)
    }

    @Test fun oldCheckinSourcesCannotQueryAfterSwitchingAccounts() = runBlocking {
        loginFirst()
        val old = listOf(true, false).map { accounts.checkins(accounts.state.value.epoch, it) }
        store.upsert(Account(secondId, "synthetic"))
        accounts.switchTo(secondId)
        val before = calls
        old.forEach {
            assertFailsWith<AccountSwitchedException> { it.fetchRecords(kotlinx.datetime.LocalDate(2026, 6, 4)) }
        }
        assertEquals(before, calls)
    }

    @Test fun oldTranscriptSourceCannotDownloadOrSubmitWithTheNextAccount() = runBlocking {
        loginFirst()
        val previous = accounts.transcript(accounts.state.value.epoch)
        store.upsert(Account(secondId, "synthetic"))
        accounts.switchTo(secondId)
        val before = calls
        assertFailsWith<AccountSwitchedException> { previous.downloadPdf(DzpzLogin.BASE_URL + "/fixture.pdf") }
        assertFailsWith<AccountSwitchedException> { previous.generatePreviewPdf(29, 2, 12) }
        assertEquals(before, calls)
    }

    @Test fun inFlightFailureAfterSwitchMapsToAccountSwitched() = runBlocking {
        loginFirst()
        store.upsert(Account(secondId, "synthetic"))
        val epoch = accounts.state.value.epoch
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        handleRequest = {
            started.complete(Unit)
            finish.await()
            throw kotlinx.io.IOException("synthetic transport failure")
        }
        val result = async { runCatching { accounts.request(epoch, fixtureRequest, null, false) } }
        try {
            withTimeout(5_000) { started.await() }
            accounts.switchTo(secondId)
        } finally {
            finish.complete(Unit)
        }
        assertTrue(withTimeout(5_000) { result.await() }.exceptionOrNull() is AccountSwitchedException)
    }

    @Test fun callerCancellationTakesPrecedenceOverAStaleEpoch() = runBlocking {
        store.upsert(Account(firstId), setActive = true)
        accounts.restore()
        val epoch = accounts.state.value.epoch
        accounts.logout()
        assertFailsWith<AccountSwitchedException> { accounts.request(epoch, fixtureRequest, null, false) }
        val failure = CompletableDeferred<Throwable?>()
        launch(start = CoroutineStart.UNDISPATCHED) {
            currentCoroutineContext().cancel()
            failure.complete(runCatching { accounts.request(epoch, fixtureRequest, null, false) }.exceptionOrNull())
        }.join()
        assertTrue(failure.await() is CancellationException)
    }

    private suspend fun loginFirst() {
        accounts.loginFromProfile(firstId, "synthetic", AccountType.UNDERGRADUATE)
    }

    private suspend fun addSecond() = accounts.addAccount(secondId, "synthetic", AccountType.UNDERGRADUATE)

    companion object {
        private const val firstId = "synthetic-a"
        private const val secondId = "synthetic-b"
        private const val fixtureRequest = "https://jwxt.xjtu.edu.cn/jwapp/fixture"
        private val publicKey by lazy {
            val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            Base64.getEncoder().encodeToString(key.public.encoded)
        }
    }
}
