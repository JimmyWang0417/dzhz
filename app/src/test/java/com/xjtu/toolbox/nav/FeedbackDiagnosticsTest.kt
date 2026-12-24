package com.xjtu.toolbox.nav

import android.app.Application
import com.xjtu.toolbox.feedback.FeedbackApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FeedbackDiagnosticsTest {
    @Test fun publicPostsNeverReadTheTicketStartupMetrics() {
        val context = RuntimeEnvironment.getApplication()
        val previous = FeedbackApi.config
        var reads = 0
        try {
            FeedbackApi.config = FeedbackApi.Config(
                versionLabel = "test", deviceLabel = "device", osLabel = "os",
                diagnostics = { reads++; "冷启动 456ms" },
            )
            val publicText = communityDiagnostics(context)
            assertTrue("设备型号" in publicText)
            assertFalse("冷启动" in publicText)
            assertEquals(0, reads)
            assertTrue("冷启动 456ms" in feedbackDiagnostics(context))
            assertEquals(1, reads)
            FeedbackApi.config = checkNotNull(FeedbackApi.config).copy(diagnostics = { "" })
            assertEquals(publicText, feedbackDiagnostics(context))
        } finally {
            FeedbackApi.config = previous
        }
    }
}
