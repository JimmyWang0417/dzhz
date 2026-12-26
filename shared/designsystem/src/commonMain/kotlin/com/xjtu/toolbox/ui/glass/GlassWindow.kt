package com.xjtu.toolbox.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.glass.coui.couiEffectsSupported
import com.xjtu.toolbox.ui.glass.coui.menu.LocalCouiMenuBackdrop
import com.xjtu.toolbox.ui.glass.coui.menu.ProvideCouiMenuBackdrop
import com.xjtu.toolbox.ui.overlay.OverlayHost
import com.xjtu.toolbox.ui.theme.ThemeRevealHost

/**
 * iOS、桌面和网页窗口的根部：覆盖层宿主（菜单、抽屉、对话框画在里面）包着整窗采样源（菜单的毛玻璃取它）。
 * 安卓在 `AppWindowActivity` 里自己搭，多了系统壁纸和帧率那几层。
 *
 * [glass]：页面用不用玻璃顶栏，见 [LocalGlassStyle]。软件渲染时菜单不采样，是实色面板。
 * [reducedEffects]：简化光效，作用于主题切换、覆盖层和页面。
 */
@Composable
fun GlassWindow(
    glass: Boolean,
    reducedEffects: Boolean = LocalReducedEffects.current,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalReducedEffects provides reducedEffects) {
        ThemeRevealHost { OverlayHost {
            ProvideCouiMenuBackdrop(isolateContent = false) { source ->
                Box(Modifier.fillMaxSize().then(source)) {
                    CompositionLocalProvider(
                        LocalGlassStyle provides glass,
                        LocalCouiMenuBackdrop provides LocalCouiMenuBackdrop.current.takeIf { couiEffectsSupported },
                        content = content,
                    )
                }
            }
        } }
    }
}
