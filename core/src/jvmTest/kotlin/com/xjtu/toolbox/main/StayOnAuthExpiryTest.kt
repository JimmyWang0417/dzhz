package com.xjtu.toolbox.main

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.auth.AuthExpiryHandler
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.BriefMessages
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class StayOnAuthExpiryTest {
    private var now = 100_000L
    private val logins = mutableListOf<CompletableDeferred<Boolean>>()
    private val notices = mutableListOf<String>()

    /** 页面在不在组合里：切走、被上面的页盖住时不在。 */
    private val opened = mutableStateOf(true)
    private val hasContent = mutableStateOf(false)

    /** 页面内容此刻有没有显示。 */
    private var shown = false
    private lateinit var page: AuthExpiryHandler

    private val host = object : AuthExpiryHandler {
        override fun onAuthExpired(route: AppRoute, onBack: () -> Unit): Unit = error("不该退回上一页")
        override suspend fun relogin(route: AppRoute): Boolean =
            CompletableDeferred<Boolean>().also { logins += it }.await()
    }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        BriefMessages.sink = { notices += it.text }
    }

    @AfterTest
    fun tearDown() {
        BriefMessages.sink = null
        Dispatchers.resetMain()
    }

    private fun expire() = page.onAuthExpired(AppRoute.Coupon, { hasContent.value }) { error("不该退回上一页") }

    @Test
    fun `重登期间离开再回来：接着等同一次登录，不从头再登`() = withPage { settle ->
        expire()
        settle()
        assertFalse(shown)

        opened.value = false
        settle()
        opened.value = true
        settle()
        assertEquals(1, logins.size)

        logins.single().complete(true)
        settle()
        assertTrue(shown)
    }

    @Test
    fun `失败之后才取到内容：提示一次并回到页面，内容再清空时不变回报错画面`() = withPage { settle ->
        expire()
        logins.single().complete(false)
        settle()
        assertFalse(shown)
        assertTrue(notices.isEmpty())

        hasContent.value = true
        settle()
        assertTrue(shown)
        assertEquals(1, notices.size)

        hasContent.value = false
        settle()
        assertTrue(shown)
        assertEquals(1, notices.size)
    }

    @Test
    fun `手机上停在失败画面：隔一阵从别的页返回也不自动登录`() = withPage { settle ->
        failThenComeBackLater(settle)
        assertEquals(1, logins.size)
        assertFalse(shown)
    }

    @Test
    fun `桌面上停在失败画面：隔一阵再打开时重试一次`() = withPage(outlivesPage = true) { settle ->
        failThenComeBackLater(settle)
        assertEquals(2, logins.size)
    }

    private fun failThenComeBackLater(settle: () -> Unit) {
        expire()
        logins.single().complete(false)
        settle()
        opened.value = false
        settle()
        now += ReloginTimes.WINDOW_MS
        opened.value = true
        settle()
    }

    private fun withPage(outlivesPage: Boolean = false, check: (settle: () -> Unit) -> Unit) = SwingUtilities.invokeAndWait {
        val owner = object : LifecycleOwner, ViewModelStoreOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val viewModelStore = ViewModelStore()
        }
        // 先放一份能拨时间的，页面取到的就是它
        owner.viewModelStore.put(pageReloginKey(AppRoute.Coupon), PageRelogin("me|coupon", ReloginTimes { now }))
        val scene = ImageComposeScene(360, 740, Density(1f)) {
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalViewModelStoreOwner provides owner,
                LocalAuthExpiry provides host,
            ) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    if (opened.value) StayOnAuthExpiry(AppRoute.Coupon, outlivesPage = outlivesPage) {
                        page = LocalAuthExpiry.current
                        DisposableEffect(Unit) {
                            shown = true
                            onDispose { shown = false }
                        }
                    }
                }
            }
        }
        var time = 0L
        val settle = { repeat(10) { time += 16_000_000L; scene.render(time) } }
        try {
            settle()
            assertTrue(shown)
            check(settle)
        } finally {
            scene.close()
            owner.viewModelStore.clear()
        }
    }
}
