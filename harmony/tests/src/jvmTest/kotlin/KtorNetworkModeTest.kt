package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.CasClient
import com.xjtu.toolbox.auth.webVpnAesCfb128
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KtorNetworkModeTest {
    @Test
    fun oldProbeCannotOverrideNewerSignalPreferencesOrAccount() = runBlocking {
        val originalId = AccountContext.activeAccountId
        val originalType = AccountContext.activeAccountType
        val originalEpoch = AccountContext.switchEpoch
        val vault = SyntheticAccountVault()
        val store = AccountStore { vault }
        val a = Account("route-a", "synthetic")
        val b = Account("route-b", "synthetic")
        store.upsert(b, setActive = false)
        store.upsert(a, setActive = true)
        var mode = SettingsStore.NETWORK_AUTO
        var allSites = false
        var probes = 0
        var started = CompletableDeferred<Unit>()
        var release = CompletableDeferred<Unit>()
        val cookieVaults = mutableMapOf<String, SyntheticAccountVault>()
        val accounts = KtorAccounts(
            store, clearBrowser = {}, clearMemory = {}, deleteData = {},
            vpn = CampusWebVpnCodec(::webVpnAesCfb128),
            networkMode = { mode },
            allSitesViaWebVpn = { allSites },
            cookieStore = { cookieVaults.getOrPut(it) { SyntheticAccountVault() } },
            clientFactory = {
                CasClient.create(engine = MockEngine { request ->
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals("https://ywtb.xjtu.edu.cn/portal-api/v2/service/networkCheck", request.url.toString())
                    probes++
                    if (started.complete(Unit)) {
                        release.await()
                        respond("""{"code":0,"data":false}""")
                    } else respond("""{"code":0,"data":true}""")
                })
            },
        )
        try {
            accounts.restore()
            val epoch = accounts.state.value.epoch
            val owner = checkNotNull(accounts.sessionFor(epoch, a.accountId))
            suspend fun awaitCondition(check: () -> Boolean) {
                withTimeout(5000) {
                    while (!check()) delay(20)
                }
            }
            suspend fun pending(action: suspend () -> Unit) {
                started = CompletableDeferred()
                release = CompletableDeferred()
                val job = launch { accounts.onNetworkChanged(true) }
                try {
                    withTimeout(5000) { started.await(); action() }
                } finally {
                    release.complete(Unit)
                    job.join()
                }
            }
            pending { accounts.onNetworkChanged(true) }
            awaitCondition { owner.cachedOnCampus() == true }
            assertEquals(true, owner.cachedOnCampus())
            assertEquals(epoch, accounts.state.value.epoch)
            assertEquals(2, probes)
            // Losing the network while a check is in flight cancels it and advances the revision.
            pending { accounts.onNetworkChanged(false) }
            assertNull(owner.cachedOnCampus())
            assertEquals(3, probes)

            // Reconnect off campus, then switch back without replacing the account session.
            pending {}
            awaitCondition { owner.cachedOnCampus() == false }
            assertEquals(false, owner.cachedOnCampus())
            accounts.onNetworkChanged(true)
            awaitCondition { owner.cachedOnCampus() == true }
            assertEquals(true, owner.cachedOnCampus())
            assertSame(owner, accounts.sessionFor(epoch, a.accountId))

            pending { allSites = true }
            delay(700)
            assertNull(owner.cachedOnCampus())
            val beforeMismatch = probes
            assertEquals(6, beforeMismatch)
            accounts.onNetworkChanged(true)
            delay(700)
            assertEquals(beforeMismatch, probes)
            allSites = false

            pending { mode = SettingsStore.NETWORK_DIRECT }
            delay(700)
            assertNull(owner.cachedOnCampus())
            accounts.onNetworkChanged(true)
            delay(700)
            mode = SettingsStore.NETWORK_VPN
            accounts.onNetworkChanged(true)
            delay(700)
            assertEquals(beforeMismatch + 1, probes)
            mode = SettingsStore.NETWORK_AUTO
            pending { accounts.switchTo(b.accountId) }
            val next = accounts.state.value.epoch
            assertTrue(accounts.ownsSession(next, b.accountId))
            awaitCondition { probes >= beforeMismatch + 2 }
            assertNull(accounts.sessionFor(next, b.accountId)?.cachedOnCampus())
            assertEquals(beforeMismatch + 2, probes)
        } finally {
            accounts.logout()
            AccountContext.activeAccountId = originalId
            AccountContext.activeAccountType = originalType
            AccountContext.switchEpoch = originalEpoch
        }
    }

    @Test
    fun changingModeRebindsTheAccountAndRejectsOldSources() = runBlocking {
        val originalId = AccountContext.activeAccountId
        val originalType = AccountContext.activeAccountType
        val originalEpoch = AccountContext.switchEpoch
        val vault = SyntheticAccountVault()
        val store = AccountStore { vault }
        val account = Account("mode-fixture", "synthetic")
        store.upsert(account, setActive = true)
        var mode = SettingsStore.NETWORK_AUTO
        var allSites = false
        var cacheResets = 0
        var clients = 0
        val cookieVaults = mutableMapOf<String, SyntheticAccountVault>()
        val accounts = KtorAccounts(
            store, clearBrowser = {}, clearMemory = { cacheResets++ }, deleteData = {},
            networkMode = { mode },
            allSitesViaWebVpn = { allSites },
            cookieStore = { cookieVaults.getOrPut(it) { SyntheticAccountVault() } },
            clientFactory = {
                clients++
                CasClient.create(engine = MockEngine { error("Rebinding must not contact a server") })
            },
        )
        try {
            accounts.restore()
            val oldEpoch = accounts.state.value.epoch
            val baselineResets = cacheResets
            val baselineClients = clients

            mode = SettingsStore.NETWORK_VPN
            accounts.applyNetworkMode()
            val newEpoch = accounts.state.value.epoch
            assertTrue(newEpoch > oldEpoch)
            assertTrue(accounts.ownsSession(newEpoch, account.accountId))
            assertFailsWith<AccountSwitchedException> { accounts.withAccount(oldEpoch) { error("Old source survived") } }
            assertTrue(accounts.withAccount(newEpoch) { it.usesNetworkMode(mode) })
            assertEquals(baselineResets + 1, cacheResets)
            assertEquals(baselineClients + 1, clients)
            assertEquals(account, store.activeAccount())

            accounts.applyNetworkMode()
            assertEquals(newEpoch, accounts.state.value.epoch)
            assertEquals(baselineClients + 1, clients)

            allSites = true
            accounts.applyNetworkMode()
            val enabledEpoch = accounts.state.value.epoch
            assertTrue(enabledEpoch > newEpoch)
            assertTrue(accounts.withAccount(enabledEpoch) { it.usesNetworkMode(mode, true) })
            assertFailsWith<AccountSwitchedException> { accounts.withAccount(newEpoch) { error("Stale session") } }
            accounts.applyNetworkMode()
            assertEquals(enabledEpoch, accounts.state.value.epoch)
            allSites = false
            accounts.applyNetworkMode()
            assertTrue(accounts.state.value.epoch > enabledEpoch)
            assertEquals(baselineClients + 3, clients)
            assertEquals(baselineResets + 3, cacheResets)
        } finally {
            accounts.logout()
            AccountContext.activeAccountId = originalId
            AccountContext.activeAccountType = originalType
            AccountContext.switchEpoch = originalEpoch
        }
    }
}
