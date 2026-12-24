package com.xjtu.toolbox.main

import android.content.Context
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.xjtu.toolbox.agent.AgentConfigStore
import com.xjtu.toolbox.agent.AndroidProactiveSource
import com.xjtu.toolbox.agent.PidaiPageText
import com.xjtu.toolbox.agent.PidaiStage
import com.xjtu.toolbox.agent.PidaiStageEnv
import com.xjtu.toolbox.agent.ProactiveRules
import com.xjtu.toolbox.agent.rememberAndroidAgentVoiceInput
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.PidaiPageContext

/** 小岱舞台在安卓上的那几件事：读界面文字、截图、语音 Key、闲话。 */
private class AndroidPidaiStageEnv(
    private val context: Context,
    /** 读文字、截图用的窗口。 */
    private val window: () -> android.view.Window?,
    /** 此刻这页不许截图（账号页这类）。 */
    private val noScreenshot: () -> Boolean,
) : PidaiStageEnv {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val chatter = AndroidProactiveSource(context)
    private val shotDir = java.io.File(context.cacheDir, "pidai_page")

    init {
        // 兜底：上次进程没来得及删的截图，启动时整个清掉
        Thread { shotDir.deleteRecursively() }.start()
    }

    override fun captureSession(): () -> Boolean = com.xjtu.toolbox.dev.DemoOptions.captureNormalSession()

    /** 从界面的无障碍语义树里读。 */
    override fun readPage(): PidaiPageText? = when (val read = PageTextReader.read(window())) {
        null -> null
        PageTextReader.PASSWORD -> PidaiPageText("（这页有密码输入，内容没有读取）", password = true)
        else -> PidaiPageText(read)
    }

    override fun screenshotAllowed(): Boolean = !noScreenshot()

    /** 截当前窗口（PixelCopy，禁止截屏的窗口会失败），缩到 720 宽存 JPEG。 */
    override fun capture(isCurrent: () -> Boolean, done: (String?) -> Unit) {
        val win = window()
        val decor = win?.decorView
        if (win == null || decor == null || decor.width == 0 || decor.height == 0) {
            done(null)
            return
        }
        val full = android.graphics.Bitmap.createBitmap(decor.width, decor.height, android.graphics.Bitmap.Config.ARGB_8888)
        runCatching {
            android.view.PixelCopy.request(win, full, { result ->
                val path = if (!isCurrent() || result != android.view.PixelCopy.SUCCESS) null else runCatching {
                    val scale = (720f / full.width).coerceAtMost(1f)
                    val small = android.graphics.Bitmap.createScaledBitmap(full, (full.width * scale).toInt(), (full.height * scale).toInt(), true)
                    shotDir.mkdirs()
                    val file = java.io.File(shotDir, "page_${System.currentTimeMillis()}.jpg")
                    file.outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }
                    if (small !== full) small.recycle()
                    file.absolutePath
                }.getOrNull()
                full.recycle()
                done(path)
            }, main)
        }.onFailure {
            full.recycle()
            done(null)
        }
    }

    override fun deleteShot(path: String) {
        java.io.File(path).delete()
    }

    override fun voiceKey(): String = runCatching { AgentConfigStore().load() }.getOrNull()?.voiceKey.orEmpty()

    override fun pokeLine(): String? =
        ProactiveRules.pickOnTap(chatter)?.also(ProactiveRules::markTapped)?.text
}

internal val LocalPidaiStage = staticCompositionLocalOf<PidaiStage> { error("PidaiStage 没装") }

/**
 * 装上这个窗口的小岱：本窗口的页面登记时记下它（[com.xjtu.toolbox.ui.components.LocalPidaiPageHost]），
 * 窗口回到前台时把它设为当前窗口，小岱读页面只读它这边的。窗口销毁时撤下，回到上一个窗口。
 */
@Composable
internal fun ProvidePidaiStage(stage: PidaiStage, content: @Composable () -> Unit) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(stage, lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) PidaiPageContext.activate(stage)
        }
        // 已经在前台时 addObserver 会立刻补发 ON_RESUME
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            PidaiPageContext.deactivate(stage)
        }
    }
    CompositionLocalProvider(
        LocalPidaiStage provides stage,
        com.xjtu.toolbox.ui.components.LocalPidaiPageHost provides stage,
        content = content,
    )
}

@Composable
internal fun rememberPidaiStage(top: () -> AppRoute?, tabTitle: () -> String?): PidaiStage {
    val context = LocalContext.current
    val voice = rememberAndroidAgentVoiceInput()
    return remember(voice) {
        PidaiStage(
            voice,
            AndroidPidaiStageEnv(
                context.applicationContext,
                window = {
                    var c: Context? = context
                    while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
                    (c as? android.app.Activity)?.window
                },
                noScreenshot = { top() is AppRoute.Accounts },
            ),
            // 带参数的深链路由（思源某门课、某个活动）和目录里那条不相等：先按相等找，再按路由类型找
            // 栈底主界面就报底栏当前那一格
            routeTitle = {
                val route = top()
                if (route == null) {
                    tabTitle()
                } else {
                    (AppServices.all.firstOrNull { it.route == route }
                        ?: AppServices.all.firstOrNull { it.route::class == route::class })?.title
                        ?: fallbackRouteTitle(route)
                }
            },
            pageKey = { top() ?: tabTitle() },
        )
    }
}

/** 不在 [AppServices.all] 里的压栈页，兜底页名。 */
private fun fallbackRouteTitle(route: AppRoute): String? = when (route) {
    AppRoute.Inbox -> "消息"
    AppRoute.Plugins -> "插件"
    is AppRoute.PluginDetail -> "插件详情"
    is AppRoute.PluginWeb -> "插件网页"
    is AppRoute.PluginTools -> "插件工具"
    is AppRoute.Plugin -> "插件"
    is AppRoute.NoticeDetail -> "通知详情"
    is AppRoute.CommunityPost -> "社区帖子"
    AppRoute.Jiaocai1 -> "教材全文"
    is AppRoute.Jiaocai1Reader -> route.title.ifBlank { "教材阅读" }
    else -> null
}

/** 公共的 [com.xjtu.toolbox.agent.PidaiStageHost] 接上安卓的键盘、侧滑返回和对话页。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PidaiStageHost(
    stage: PidaiStage,
    top: AppRoute?,
    loginState: AppLoginState,
    open: (AppRoute) -> Unit,
    demo: Boolean = false,
) = com.xjtu.toolbox.agent.PidaiStageHost(
    stage = stage,
    top = top,
    open = open,
    demo = demo,
    // 看键盘要去哪，不看此刻多高：收起小岱时键盘还在往下走，按高度算会把边上那只藏一下再放出来
    imeShown = WindowInsets.imeAnimationTarget.getBottom(LocalDensity.current) > 0,
    // 贴着边，横着拎它时别触发系统的侧滑返回
    grip = Modifier.systemGestureExclusion(),
) { onNavigate, onBack ->
    AgentRoutePage(loginState = loginState, onNavigate = onNavigate, onBack = onBack, inHoverPanel = true)
}
