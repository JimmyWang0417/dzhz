package com.xjtu.toolbox.sports

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.xjtu.toolbox.agent.pidaiHiddenByPage
import com.xjtu.toolbox.testing.ComposeTestApplication
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class)
class SportsRunPidaiTest {
    @get:Rule val compose = createComposeRule()

    /** #1170：只有实时乐跑页不要小岱，离开就恢复。 */
    @Test
    fun `实时乐跑页开着时不放小岱，离开恢复`() {
        var running by mutableStateOf(false)
        compose.setContent { MiuixTheme { if (running) SportsRunWebScreen(site = null, accountId = "synthetic") {} } }
        compose.runOnIdle { assertFalse(pidaiHiddenByPage); running = true }
        compose.runOnIdle { assertTrue(pidaiHiddenByPage); running = false }
        compose.runOnIdle { assertFalse(pidaiHiddenByPage) }
    }
}
