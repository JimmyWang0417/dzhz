package com.xjtu.toolbox.attendance

import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.view.allViews
import com.xjtu.toolbox.testing.ComposeTestApplication
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** 用 AndroidView 的真实组合和释放路径检查请求顺序；Robolectric 的 WebView 不访问学校服务器。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
class FaceCheckInPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun web() = compose.activity.window.decorView.allViews.filterIsInstance<WebView>().singleOrNull()

    @Test fun retryReevaluatesStorageAndOpensSingleAccountPageWithoutAppLogin() {
        var attempts = 0
        var logins = 0
        compose.setContent {
            DzhzTheme {
                var attempt by remember { mutableIntStateOf(0) }
                key(attempt) {
                    FaceCheckInPage(
                        "alice", 1, { true },
                        prepare = {
                            if (++attempts == 1) error("storage initialization failed")
                            FaceStorage.SINGLE_ACCOUNT
                        },
                        login = { _, _ -> logins++ },
                        onRetry = { attempt++ },
                        target = FaceCheckInTarget(),
                        close = {},
                    )
                }
            }
        }
        compose.runOnIdle { assertNull(web()) }
        compose.onNodeWithText("重试").performClick()
        compose.runOnIdle {
            assertEquals(2, attempts)
            assertEquals(0, logins)
            assertEquals(FACE_CHECK_IN_URL, shadowOf(checkNotNull(web())).lastLoadedUrl)
        }
    }

    @Test fun disabledEntryRequiresAnotherUserAttemptEvenIfItReopens() {
        var allowed = false
        var evaluations = 0
        compose.setContent {
            DzhzTheme {
                var attempt by remember { mutableIntStateOf(0) }
                key(attempt) {
                    FaceVerificationFrame(
                        target = FaceCheckInTarget(),
                        onClose = {},
                        onRetry = { attempt++ },
                        pageUrl = { FACE_CHECK_IN_URL },
                        evaluate = {
                            evaluations++
                            if (allowed) "requested" else "failed"
                        },
                    ) {}
                }
            }
        }
        compose.waitUntil(5_000) { evaluations > 0 }
        compose.onNodeWithText("重试").assertExists()
        compose.runOnIdle { allowed = true }
        compose.mainClock.advanceTimeBy(20_000)
        compose.runOnIdle { assertEquals(1, evaluations) }
        compose.onNodeWithText("重试").performClick()
        compose.waitUntil(5_000) { evaluations > 1 }
    }

    @Test fun switchedAccountWhileLoginPendingNeverLoadsThePage() {
        val cookie = CompletableDeferred<Unit>()
        var active = true
        compose.setContent {
            DzhzTheme {
                FaceCheckInPage(
                    "alice", 1, { active },
                    prepare = { FaceStorage.CONFIRMED },
                    login = { _, _ -> cookie.await() },
                    onRetry = {},
                    target = FaceCheckInTarget(web = true),
                    close = {},
                )
            }
        }
        val web = compose.runOnIdle { checkNotNull(web()) }
        compose.runOnIdle {
            assertNull(shadowOf(web).lastLoadedUrl)
            active = false
            cookie.complete(Unit)
        }
        compose.onNodeWithText("账号已切换，请重新进入签到页").assertExists()
        compose.runOnIdle { assertNull(shadowOf(web).lastLoadedUrl) }
    }
}
