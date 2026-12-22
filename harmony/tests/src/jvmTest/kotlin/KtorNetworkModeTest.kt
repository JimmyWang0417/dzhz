package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.CasClient
import com.xjtu.toolbox.settings.SettingsStore
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class KtorNetworkModeTest {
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
        val accounts = KtorAccounts(
            store, clearBrowser = {}, clearMemory = { cacheResets++ }, deleteData = {},
            networkMode = { mode },
            allSitesViaWebVpn = { allSites },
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
