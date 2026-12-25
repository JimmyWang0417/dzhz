package com.xjtu.toolbox.onboarding

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.SettingsStore
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FirstRunOnboardingTest {
    @Test
    fun firstAcceptanceSurvivesRestartBeforeRestore() {
        val fixture = Fixture("restart")
        val initial = fixture.reopen()
        assertFalse(initial.consumeAccountsRedirect(restoreReady = true, hasCredentials = false))
        initial.acceptEula()
        assertTrue(fixture.settings.eulaAccepted)
        assertFalse(fixture.reopen().consumeAccountsRedirect(restoreReady = false, hasCredentials = false))

        assertTrue(fixture.reopen().consumeAccountsRedirect(restoreReady = true, hasCredentials = false))
        assertTrue(fixture.onboarding.getBoolean("done", false))
        assertFalse(fixture.reopen().consumeAccountsRedirect(restoreReady = true, hasCredentials = false))
    }

    @Test
    fun restoredCredentialsConsumeFirstRunEvenWithoutRedirect() {
        val fixture = Fixture("with_credentials")
        fixture.reopen().acceptEula()

        assertFalse(fixture.reopen().consumeAccountsRedirect(restoreReady = true, hasCredentials = true))
        assertTrue(fixture.reopen().isDone)
        assertFalse(fixture.reopen().consumeAccountsRedirect(restoreReady = true, hasCredentials = false))
    }

    @Test
    fun previouslyAcceptedInstallWithoutPendingKeepsItsNormalLaunch() {
        val fixture = Fixture("existing_acceptance")
        fixture.settings.eulaAccepted = true

        fixture.reopen().acceptEula()
        assertFalse(fixture.reopen().consumeAccountsRedirect(restoreReady = true, hasCredentials = false))
    }

    @Test
    fun acceptingAnUpdatedAgreementDoesNotStartOnboarding() {
        val fixture = Fixture("agreement_update")
        fixture.settingsStore.putInt("eula_accepted_version", SettingsStore.EULA_VERSION - 1)
        assertFalse(fixture.settings.eulaAccepted)

        fixture.reopen().acceptEula()
        assertTrue(fixture.settings.eulaAccepted)
        assertFalse(fixture.reopen().consumeAccountsRedirect(restoreReady = true, hasCredentials = false))
    }

    @Test
    fun existingBooleanDoneMarkerSuppressesOnboarding() {
        val fixture = Fixture("legacy_done")
        fixture.onboarding.putBoolean("done", true)
        assertTrue(fixture.reopen().isDone)

        fixture.reopen().acceptEula()
        assertFalse(fixture.reopen().consumeAccountsRedirect(restoreReady = true, hasCredentials = false))
    }

    @Test
    fun pendingWriteFailureLeavesAgreementUnaccepted() {
        val fixture = Fixture("pending_write_failure")
        val failingStore = object : KeyValueStore by fixture.onboarding {
            override fun putStringDurably(key: String, value: String?) {
                error("test write failure")
            }
        }

        assertFailsWith<IllegalStateException> {
            FirstRunOnboarding(fixture.settings, failingStore).acceptEula()
        }
        assertFalse(fixture.settings.eulaAccepted)
        fixture.reopen().acceptEula()
        assertTrue(fixture.reopen().consumeAccountsRedirect(restoreReady = true, hasCredentials = false))
    }

    @Test
    fun pendingCannotBeConsumedWhenAgreementWriteWasInterrupted() {
        val fixture = Fixture("agreement_write_failure")
        val failingStore = object : KeyValueStore by fixture.settingsStore {
            override fun putInt(key: String, value: Int) {
                error("test write failure")
            }
        }

        assertFailsWith<IllegalStateException> {
            FirstRunOnboarding(SettingsStore(failingStore), fixture.onboarding).acceptEula()
        }
        assertFalse(fixture.reopen().consumeAccountsRedirect(restoreReady = true, hasCredentials = false))

        fixture.reopen().acceptEula()
        assertTrue(fixture.reopen().consumeAccountsRedirect(restoreReady = true, hasCredentials = false))
    }

    private class Fixture(name: String) {
        private val settingsName = "first_run_settings_test_$name"
        private val onboardingName = "first_run_onboarding_test_$name"
        val settingsStore = keyValueStore(settingsName).apply { clear() }
        val onboarding = keyValueStore(onboardingName).apply { clear() }
        val settings = SettingsStore(settingsStore)

        fun reopen() = FirstRunOnboarding(
            SettingsStore(keyValueStore(settingsName)),
            keyValueStore(onboardingName),
        )
    }
}
