package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.account.SyntheticAccountVault
import com.xjtu.toolbox.settings.SettingsStore
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.*

class ReminderSessionTest {
    private val vault = SyntheticAccountVault()
    private val store = AccountStore { vault }
    private val owner = "fixture-reminder"
    private val account = Account(owner, "fixture", fpVisitorId = "fixture", lastUsedAt = 1L,
        rsaPublicKey = publicKey, rsaKeyTime = System.currentTimeMillis())
    private val clients = mutableListOf<CasClient>()
    private val requests = mutableListOf<String>()
    private var onRedirect: () -> Unit = {}
    private val sessions = ReminderSessions(null, store, { SettingsStore.NETWORK_DIRECT }, { true }) {
        CasClient.create(engine = MockEngine { request ->
            requests += request.url.encodedPath
            when (request.url.encodedPath) {
                "/sa/auth/cas/login/student-pc" -> {
                    onRedirect()
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location,
                        "https://login.xjtu.edu.cn/cas/login?service=synthetic"))
                }
                "/cas/login" -> respond("""<title>Safety Verify</title><form id="fm1">
                    <input name="execution" value="synthetic"><input name="secState" value="synthetic">
                    <input name="_eventId" value="submit"></form>""")
                else -> error("Unexpected request")
            }
        }).also { clients += it }
    }

    @Test fun rejectsDisabledLockedAnonymousDemoAndStaleOwnersBeforeOpeningClients() = runBlocking {
        val unopened = ReminderSessions(null, AccountStore { error("vault opened") })
        assertNull(unopened.read(owner, { false }) { "disabled" })
        assertNull(unopened.read(DEMO_ACCOUNT_ID, { true }) { "demo" })
        assertNull(sessions.read(owner, { true }) { "missing" })
        store.upsert(account.copy(password = ""), setActive = true)
        assertNull(sessions.read(owner, { true }) { "empty" })
        store.upsert(account)
        assertNull(sessions.read("another", { true }) { "stale" })
        vault.locked = true
        assertNull(sessions.read(owner, { true }) { "locked" })
        assertTrue(clients.isEmpty())
    }

    @Test fun closesEachRunAndDiscardsResultsAfterSwitchReactivationDisableOrCancellation() = runBlocking {
        store.upsert(account, setActive = true)
        vault.rejectTableWrite = true
        vault.rejectActivationWrite = true
        assertEquals("ok", sessions.read(owner, { true }) {
            assertTrue(it.usesNetworkMode(SettingsStore.NETWORK_DIRECT, true))
            assertEquals(account, it.account)
            "ok"
        })
        vault.rejectActivationWrite = false
        vault.rejectTableWrite = false
        assertNull(sessions.read(owner, { true }) { store.clearActive(); "stale" })
        store.setActive(owner)
        assertNull(sessions.read(owner, { true }) {
            store.upsert(account.copy(lastUsedAt = 2L), setActive = true)
            "old"
        })
        var enabled = true
        assertNull(sessions.read(owner, { enabled }) { enabled = false; "disabled" })
        assertFailsWith<CancellationException> {
            sessions.read<Unit>(owner, { true }) { throw CancellationException("cancelled") }
        }
        assertEquals(5, clients.size)
        assertTrue(clients.all { it.callContext.isCancelled })
    }

    @Test fun disabledDuringLoginStopsBeforeFollowingCasRedirect() = runBlocking {
        store.upsert(account, setActive = true)
        var enabled = true
        onRedirect = { enabled = false }
        assertNull(sessions.read(owner, { enabled }) { it.loginSite(LoginType.ATTENDANCE) })
        assertEquals(listOf("/sa/auth/cas/login/student-pc"), requests)
        assertTrue(clients.single().callContext.isCancelled)
    }

    @Test fun challengeStopsEvenInteractiveDefaultsAndDiscardsCaughtFallback() = runBlocking {
        store.upsert(account, setActive = true)
        assertNull(sessions.read(owner, { true }) { session ->
            assertFailsWith<MfaRequiredException> { session.loginSite(LoginType.ATTENDANCE) }
            assertFailsWith<AccountSwitchedException> { session.loginSite(LoginType.ATTENDANCE) }
            "partial result"
        })
        assertEquals(listOf("/sa/auth/cas/login/student-pc", "/cas/login"), requests)
        assertTrue(clients.single().callContext.isCancelled)
    }

    private companion object {
        val publicKey by lazy {
            val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            Base64.getEncoder().encodeToString(key.public.encoded)
        }
    }
}
