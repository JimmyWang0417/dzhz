package com.xjtu.toolbox.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.xjtu.toolbox.main.SiteLoginHost
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import io.github.dzhz.ui.nav.ExpandOrigins
import io.github.dzhz.ui.nav.PageHost
import io.github.dzhz.ui.nav.pageStackOf
import io.github.dzhz.ui.nav.rememberZoomOrigin
import io.github.dzhz.ui.nav.rootPage
import io.github.dzhz.ui.nav.zoomOrigin
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher

@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class AwaitHomeSettledTest {
    private val pageHost = object : MobilePageHost {
        override val login: SiteLoginHost get() = error("演示账号不登录")
        override val isDemo = true
        override fun isOnline(): Boolean? = true
    }

    @AfterTest
    fun reset() = ExpandOrigins.clear()

    @Test
    fun `返回途中数据到了，等页面缩回卡片才放行，平时不拖延`() = SwingUtilities.invokeAndWait {
        val owner = object : LifecycleOwner, ViewModelStoreOwner, NavigationEventDispatcherOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val viewModelStore = ViewModelStore()
            override val navigationEventDispatcher = NavigationEventDispatcher()
        }
        val stack = pageStackOf(AppRoute.Main)
        val arrivals = mutableIntStateOf(0)
        var released = false
        lateinit var openCard: () -> Unit
        // 超时和动画用同一个虚拟时钟，机器慢不会让等待提前到点。
        // 不换 Dispatchers.Main：导航的生命周期会同步等主线程回应，换成虚拟时钟就互相等死
        val clock = StandardTestDispatcher()
        val scene = ImageComposeScene(360, 740, Density(1f), coroutineContext = clock) {
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalViewModelStoreOwner provides owner,
                LocalNavigationEventDispatcherOwner provides owner,
                LocalAppNavBack provides {},
            ) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    PageHost(stack, {}) { expand ->
                        rootPage<AppRoute.Main>(stack) {
                            val card = rememberZoomOrigin(16.dp)
                            openCard = {
                                card.open(AppRoute.Tips) {
                                    ExpandOrigins.onPush(AppRoute.Tips, aboveRoot = true)
                                    stack.add(AppRoute.Tips)
                                }
                            }
                            Box(Modifier.size(120.dp).zoomOrigin(card))
                            LaunchedEffect(arrivals.intValue) {
                                if (arrivals.intValue == 0) return@LaunchedEffect
                                awaitHomeSettled()
                                released = true
                            }
                        }
                        mobilePage<AppRoute.Tips>(pageHost, expand(AppRoute.Tips::class)) { Box(Modifier.fillMaxSize()) }
                    }
                }
            }
        }
        var time = 0L
        fun frames(count: Int) = repeat(count) {
            clock.scheduler.advanceTimeBy(16L)
            time += 16_000_000L
            scene.render(time).close()
            clock.scheduler.runCurrent()
        }
        try {
            frames(30)
            arrivals.intValue++
            frames(4)
            assertTrue(released, "没有动画时应当马上放行")

            openCard()
            frames(80)
            assertNull(ExpandOrigins.contentTransition.value, "打开的动画应当已经播完")

            stack.removeAt(stack.lastIndex)
            frames(5)
            assertNotNull(ExpandOrigins.contentTransition.value, "应当正在缩回卡片")
            released = false
            arrivals.intValue++
            var waited = 0
            while (!released && waited < 90) {
                frames(1)
                waited++
            }
            assertTrue(released, "动画播完后应当放行")
            assertNull(ExpandOrigins.contentTransition.value, "只等了 $waited 帧，页面还没缩回原处")
        } finally {
            scene.close()
            owner.viewModelStore.clear()
        }
    }
}
