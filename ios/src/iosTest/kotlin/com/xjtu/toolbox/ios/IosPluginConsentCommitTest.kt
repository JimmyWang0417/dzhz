package com.xjtu.toolbox.ios

import com.xjtu.toolbox.plugin.PluginInstallReview
import com.xjtu.toolbox.plugin.PluginManifest
import com.xjtu.toolbox.plugin.PluginRecord
import com.xjtu.toolbox.plugin.installRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class IosPluginConsentCommitTest {
    private val grants = listOf("cap.http")

    private fun review(version: Int, previous: PluginRecord? = null) = object : PluginInstallReview {
        override val previousRecord = previous
        override val manifest = PluginManifest(
            id = "top.dzhz.consent",
            name = "Demo",
            versionCode = version,
            type = "js",
            jsRuntime = "js-v1",
            requiredCapabilities = grants,
        )
    }

    @Test
    fun consentFailurePreventsArchiveCommitAndAllowsSameVersionRetry() = runTest {
        val pending = review(1)
        val installed = mutableListOf<PluginRecord>()
        val commit: suspend () -> Unit = { installed += pending.installRecord("signer", 1L) }
        assertFailsWith<IllegalStateException> {
            pending.commitWithIosConsent(installed, grants, emptyList(), "market", { _, _ -> error("disk full") }, commit)
        }
        assertTrue(installed.isEmpty())

        val saved = mutableMapOf<String, String?>()
        pending.commitWithIosConsent(installed, grants, emptyList(), "market", saved::put, commit)
        val record = installed.single()
        val restored = iosPluginHostEnvironment(120).applyIosConsent(record, saved[record.manifest.iosConsentKey])
        assertTrue(restored.enabled)
        assertEquals(grants, restored.grantedCapabilities)
        assertEquals("market", restored.updateSource)
        val beforeStaleReview = saved.toMap()
        assertFailsWith<IllegalStateException> {
            pending.commitWithIosConsent(installed, grants, emptyList(), "stale", saved::put, commit)
        }
        assertEquals(beforeStaleReview, saved)
    }

    @Test
    fun failedArchiveUpdateLeavesOldVersionAuthorized() = runTest {
        val initial = review(1)
        val saved = mutableMapOf<String, String?>()
        initial.commitWithIosConsent(emptyList(), grants, emptyList(), "first", saved::put) {}
        val current = initial.installRecord("signer", 1L)
        val update = review(2, current)
        fun restored() = iosPluginHostEnvironment(120).applyIosConsent(current, saved[current.manifest.iosConsentKey])
        assertFailsWith<IllegalStateException> {
            update.commitWithIosConsent(listOf(current), grants, emptyList(), "next", saved::put) {
                assertEquals("first", restored().updateSource)
                assertTrue(restored().enabled)
                error("registry write failed")
            }
        }
        assertTrue(restored().enabled)
        assertEquals("first", restored().updateSource)
        assertNull(saved[update.manifest.iosConsentKey])
    }
}
