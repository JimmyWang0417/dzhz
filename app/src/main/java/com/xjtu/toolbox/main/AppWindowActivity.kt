package com.xjtu.toolbox.main

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import com.xjtu.toolbox.nav.rememberScreenCornerPx
import com.xjtu.toolbox.platform.LocalWindowCornerRadiusPx
import com.xjtu.toolbox.ui.theme.ThemeRevealHost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.preferredFrameRate
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjtu.toolbox.data.AppearanceSettings
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.ui.components.LocalBuildNotices
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.glass.coui.menu.ProvideCouiMenuBackdrop
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme

/**
 * 显示页面的窗口的共同底子：主界面（`MainActivity`）和一镜到底的独立页（`SeamlessPageActivity`）都从这里派生。
 *
 * 窗口级的规矩只写这一份，两个窗口不各写各的：手机锁竖屏、换了版本不还原旧界面状态、
 * 边到边、按键撞上过期排版不闪退，以及 [setWindowContent] 包的那几层（主题、系统壁纸、同窗口覆盖层、
 * 菜单材质的采样源、高帧率）。以前这些只写在主界面上，一镜到底的窗口里菜单退回旧样式、会横过来、
 * 输入框可能闪退。
 */
abstract class AppWindowActivity : ComponentActivity() {

    /** 这次 [onCreate] 真正用来还原的界面状态：装了新版之后是 null，见 [onCreate]。 */
    protected var restoredState: Bundle? = null
        private set

    /** 这一版装上的时间：更新、重装都会变，同一版内恒定。 */
    private fun installedAt(): Long =
        runCatching { packageManager.getPackageInfo(packageName, 0).lastUpdateTime }.getOrDefault(0L)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(KEY_INSTALLED_AT, installedAt())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 装了新版（含重装）后不还原上一版留下的界面状态：旧版的页面、列表位置对新版不一定成立。
        // 系统回收进程后的普通还原照旧
        restoredState = savedInstanceState?.takeIf { it.getLong(KEY_INSTALLED_AT) == installedAt() }
        super.onCreate(restoredState)
        applyOrientationPolicy(resources.configuration)
        // 要定位的页（活动签到、小岱地图）的权限弹窗得由盖在最上面的这个窗口发起
        com.xjtu.toolbox.agent.AgentLocation.register(this)
        // 导航条全透明，三键导航由系统自己保证对比度；两个窗口一致，起止两端系统栏不跳色
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT))
    }

    /**
     * 窗口内容的外壳。
     *
     * 同窗口覆盖层宿主（`OverlayHost`）包在采样源外面：顶栏圆钮变成菜单、格子长成弹层这类「元素变成浮层」
     * 画在这个窗口自己的根部、所有内容之上，和元素同一帧上屏（Popup 是另一个窗口，做不到）；
     * 它又不在采样源录制的那一层里，菜单采样时采不到自己。
     * 采样源是 COUI 菜单毛玻璃 / 描边材质取被盖住内容的地方；`isolateContent = false` 是 COUI demo 用的模式。
     * 帧率声明成高档：自适应刷新率的屏上没人声明时实测只有 30 帧。
     */
    protected fun setWindowContent(content: @Composable () -> Unit) {
        val appearance = AppearanceSettings.get(this)
        setContent {
            val darkMode by appearance.darkMode.collectAsStateWithLifecycle()
            val reducedEffects by appearance.reducedEffects.collectAsStateWithLifecycle()
            val dynamicColor by appearance.dynamicColor.collectAsStateWithLifecycle()
            val customColorHex by appearance.customColorHex.collectAsStateWithLifecycle()
            val customDarkColorHex by appearance.customDarkColorHex.collectAsStateWithLifecycle()
            XJTUToolBoxTheme(
                useHomeWallpaperSeed = true,
                darkModeOverride = darkMode,
                dynamicColor = dynamicColor,
                customColorHex = customColorHex,
                customDarkColorHex = customDarkColorHex,
            ) {
                // 主题转场和覆盖层都在页面外，简化光效需要从窗口根部传入。
                CompositionLocalProvider(
                    LocalBuildNotices provides buildNotices,
                    LocalWindowCornerRadiusPx provides rememberScreenCornerPx(),
                    LocalReducedEffects provides reducedEffects,
                ) {
                ThemeRevealHost { SystemWallpaperWindow {
                    com.xjtu.toolbox.ui.overlay.OverlayHost {
                        ProvideCouiMenuBackdrop(isolateContent = false) { windowSource ->
                            Box(
                                Modifier.fillMaxSize()
                                    .preferredFrameRate(androidx.compose.ui.FrameRateCategory.High)
                                    .then(windowSource),
                            ) { content() }
                        }
                    }
                } }
                }
            }
        }
    }

    /**
     * 手机锁竖屏，平板（最短边 ≥ 600dp，含折叠屏展开）随意转。
     * 只在手机 / 平板结论变化时才改方向，否则会把视频全屏的横屏掰回去。
     */
    private var lastIsTablet: Boolean? = null

    private fun applyOrientationPolicy(config: Configuration) {
        val isTablet = config.smallestScreenWidthDp >= 600
        if (isTablet == lastIsTablet) return
        lastIsTablet = isTablet
        val want = if (isTablet) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (requestedOrientation != want) requestedOrientation = want
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientationPolicy(newConfig)
        AppLocale.notifySystemLocaleChanged()
    }

    /**
     * 输入框里的文字刚被改短、排版还没跟上时按键，Compose 会抛 offset out of bounds，整个 App 闪退。
     * 这一次按键丢掉就行，下一帧排版更新后输入照常。
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = try {
        super.dispatchKeyEvent(event)
    } catch (e: IllegalArgumentException) {
        if (e.message?.contains("is out of bounds") != true) throw e
        Log.w("AppWindowActivity", "dropped key event on stale text layout", e)
        true
    }

    private companion object {
        /** 存进界面状态的「保存时装的是哪一版」（[installedAt]）。 */
        const val KEY_INSTALLED_AT = "installed_at"
    }
}
