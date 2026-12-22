package com.xjtu.toolbox.bulletin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class MobileUpdatesTest {
    private class Channel(var latestRelease: MobileRelease?) : MobileUpdateChannel {
        override val id = "fixture"
        var checks = 0
        var opens = 0
        var fallback = 0
        var failRead = false
        var failOpen = false
        var allowFallback = false
        override suspend fun latest(): MobileRelease? {
            checks++
            if (failRead) error("offline")
            return latestRelease
        }
        override suspend fun open(release: MobileRelease): Boolean {
            opens++
            if (failOpen) error("unavailable")
            return true
        }
        override suspend fun openListing(): Boolean {
            fallback++
            return allowFallback
        }
    }

    private val notice = BulletinRules.syntheticUpdate("2.0", "remote").copy(
        synthesized = false, targetVersion = "2.0", targetVersionCode = 20,
        url = "https://example.invalid/android.apk", forceBelow = "1.5",
    )

    @Test fun codesWinBeforeOptionalDevComparisonAndSemver() {
        assertTrue(isNewerMobileVersion("3.0", 10, "2.0", 11) { error("code wins") })
        assertFalse(isNewerMobileVersion("3.0", 10, "4.0", 9))
        assertTrue(isNewerMobileVersion("2.0-beta.1", 10, "2.0", 10))
        assertFalse(isNewerMobileVersion("2.0", 10, "2.0", 0))
        assertTrue(isNewerMobileVersion("2.0-dev.local", 0, "2.0-dev.1", 0) { true })
    }

    @Test fun unavailableOrCurrentNeverExposeAPackageOrAForceDialog() = runTest {
        val absent = MobileUpdates("1.0", 10, null)
        assertEquals(MobileUpdateStatus.Unavailable, absent.check())
        assertNull(absent.applicable(notice))
        assertNull(absent.synthetic())
        assertFalse(absent.open())
        for (release in listOf(null, MobileRelease("1.0", 10), MobileRelease("3.0", 9))) {
            val channel = Channel(release)
            val updates = MobileUpdates("1.0", 10, channel)
            assertEquals(MobileUpdateStatus.Current, updates.check())
            assertNull(updates.applicable(notice))
            assertNull(updates.synthetic())
            assertFalse(updates.open())
            assertEquals(0, channel.opens)
        }
    }

    @Test fun normalAndForcedOnlyUseConfirmedReleasesAndChannels() = runTest {
        val channel = Channel(MobileRelease("1.2", 12))
        val updates = MobileUpdates("1.0", 10, channel)
        updates.check()
        assertNull(updates.applicable(notice))
        assertEquals(BulletinLevel.UPDATE, updates.synthetic()?.level)
        assertNull(BulletinRules.pickLaunchDialog(listOfNotNull(updates.synthetic())))
        channel.latestRelease = MobileRelease("2.0", 20)
        updates.check()
        updates.check(onlyIfUnchecked = true)
        assertEquals(2, channel.checks)
        val forced = assertNotNull(updates.applicable(notice))
        assertEquals(BulletinLevel.FORCE_UPDATE, forced.level)
        assertNull(forced.url)
        assertEquals(0, channel.opens)
        assertTrue(updates.open())
        assertEquals(1, channel.opens)
        channel.latestRelease = MobileRelease("2.0", 20, forceBelow = "1.5")
        updates.check()
        assertEquals(BulletinLevel.FORCE_UPDATE, BulletinRules.pickLaunchDialog(listOfNotNull(updates.synthetic()))?.level)
    }

    @Test fun failuresFallBackOnlyWithinChannelAndDiscardStaleUpdates() = runTest {
        val channel = Channel(MobileRelease("2.0", 20, "1.5"))
        val updates = MobileUpdates("1.0", 10, channel)
        updates.check()
        channel.failOpen = true
        channel.allowFallback = true
        assertTrue(updates.open())
        assertEquals(1, channel.fallback)
        channel.allowFallback = false
        assertFalse(updates.open())
        assertEquals(MobileUpdateStatus.Failed, updates.status.value)
        assertNull(updates.synthetic())
        updates.check()
        channel.failRead = true
        assertEquals(MobileUpdateStatus.Failed, updates.check())
        assertNull(updates.applicable(notice))
        assertFalse(updates.open())
        assertEquals(2, channel.fallback)
    }

    @Test fun marketBridgeAcceptsOnlyCurrentAppMetadataAndOpensOnlyOnRequest() = runTest {
        var response = "current"
        var opens = 0
        val market = MarketUpdateChannel("fixture", { response }, { opens++; true })
        val updates = MobileUpdates("1.0", 10, market)
        assertEquals(MobileUpdateStatus.Current, updates.check())
        assertFalse(updates.open())
        for (invalid in listOf(
            "", "unavailable", """{"version":"2.0","code":0}""", """{"version":"2.0","code":"20"}""",
            """{"version":"android.apk","code":20}""", """{"version":"2.0","code":20,"url":"android.apk"}""",
        )) {
            response = invalid
            assertEquals(MobileUpdateStatus.Failed, updates.check())
            assertNull(updates.applicable(notice))
            assertFalse(updates.open())
        }
        response = """{"version":"2.0","code":20}"""
        assertIs<MobileUpdateStatus.Available>(updates.check())
        assertEquals(BulletinLevel.FORCE_UPDATE, updates.applicable(notice)?.level)
        assertEquals(0, opens)
        assertTrue(updates.open())
        assertEquals(1, opens)
    }

    @Test fun expiredOwnerCannotPublishACheckOrAttemptAnOpeningFallback() = runTest {
        var current = true
        var expireDuringCheck = true
        var calls = 0
        var fallbacks = 0
        val channel = object : MobileUpdateChannel {
            override val id = "fixture"
            override suspend fun latest(): MobileRelease {
                calls++
                if (expireDuringCheck) current = false
                return MobileRelease("2.0", 20)
            }
            override suspend fun open(release: MobileRelease): Boolean {
                current = false
                return false
            }
            override suspend fun openListing(): Boolean {
                fallbacks++
                return true
            }
        }
        val updates = MobileUpdates("1.0", 10, channel) { current }
        assertEquals(MobileUpdateStatus.Unavailable, updates.check())
        assertNull(updates.applicable(notice))
        assertNull(updates.synthetic())
        updates.check()
        assertEquals(1, calls)
        current = true
        expireDuringCheck = false
        updates.check()
        assertFalse(updates.open(notice.copy(targetVersionCode = 21)))
        assertTrue(current)
        assertFalse(updates.open(notice))
        assertFalse(current)
        assertEquals(0, fallbacks)
        assertNull(updates.synthetic())
    }

    @Test fun missingChannelNeverLeaksPackageLinksThroughOrdinaryText() {
        val updates = MobileUpdates("1.0", 10, null)
        val text = notice.copy(level = BulletinLevel.INFO, forceBelow = null,
            url = "https://example.invalid/app.APK?from=notice")
        assertNull(assertNotNull(updates.applicable(text)).url)
        assertNull(assertNotNull(updates.historical(text, null)).url)
        assertNull(updates.historical(notice, notice))
    }

    @Test fun cancellationNeverOpensAFallback() = runTest {
        val channel = object : MobileUpdateChannel {
            override val id = "fixture"
            override suspend fun latest() = MobileRelease("2.0", 20)
            override suspend fun open(release: MobileRelease): Boolean = throw CancellationException()
            override suspend fun openListing(): Boolean = error("cancelled")
        }
        val updates = MobileUpdates("1.0", 10, channel)
        updates.check()
        assertFailsWith<CancellationException> { updates.open() }
    }
}
