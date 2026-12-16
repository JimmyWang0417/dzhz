package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.*
import kotlinx.coroutines.runBlocking

/** The real controller, transaction layer, CAS and vault schema with only the OS and server replaced. */
class KtorAccountsTest {
    private val original = AccountContext.activeAccountId
    private val originalType = AccountContext.activeAccountType
    private val vault = Vault()
    private val store = AccountStore { vault }
    private val erased = mutableListOf<String>()
    private var calls = 0
    private var rejectLanding = false
    private var landings = 0
    private val accounts = KtorAccounts(store, {}, {}, erased::add) {
        CasClient.create(engine = MockEngine { req ->
            calls++
            when {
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
    }

    @Test fun profileCommitsOnlyAfterCasAndLogoutKeepsTheRecord() = runBlocking {
        accounts.restore()
        assertEquals(0, calls)
        accounts.loginFromProfile("synthetic-a", "fixture-value", AccountType.UNDERGRADUATE)
        assertTrue(calls >= 5)
        assertTrue(store.activeAccount()?.password == "fixture-value")
        val identity = accounts.state.value
        assertTrue(identity.active?.accountId == "synthetic-a")
        assertTrue(identity.accounts.single().password.isEmpty())
        assertTrue(identity.active?.fpVisitorId == null)
        assertTrue(store.activeAccount()?.fpVisitorId?.length == 32)
        val before = calls
        accounts.restore()
        assertEquals(before, calls)
        assertEquals(identity.epoch, accounts.state.value.epoch)
        accounts.logout()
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
        assertEquals(0, calls)
        vault.locked = false
        accounts.restore()
        assertFalse(accounts.state.value.unavailable)
        assertTrue(accounts.state.value.active?.accountId == "fixture-c")
        assertEquals(0, calls)
        accounts.logout()
    }

    private class Vault : KeyValueStore {
        var locked = false
        private val values = mutableMapOf<String, String?>()
        override fun getString(key: String): String? {
            if (locked) throw SecureStoreUnavailable("query", -1)
            return values[key]
        }
        override fun putString(key: String, value: String?) {
            if (locked) throw SecureStoreUnavailable("write", -1)
            values[key] = value
        }
        override fun remove(key: String) { values.remove(key) }
        override fun contains(key: String) = key in values
        override fun clear() = values.clear()
        override fun getBoolean(key: String, default: Boolean) = default
        override fun putBoolean(key: String, value: Boolean) = error("unexpected")
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) = error("unexpected")
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) = error("unexpected")
    }

    companion object {
        private val publicKey by lazy {
            val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            Base64.getEncoder().encodeToString(key.public.encoded)
        }
    }
}
