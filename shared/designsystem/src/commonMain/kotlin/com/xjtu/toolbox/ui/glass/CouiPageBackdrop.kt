package com.xjtu.toolbox.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.ui.glass.coui.CouiBackdrop
import com.xjtu.toolbox.ui.glass.coui.CouiBarSurface
import com.xjtu.toolbox.ui.glass.coui.LocalCouiDarkTheme
import com.xjtu.toolbox.ui.glass.coui.MobileBarRenderer
import com.xjtu.toolbox.ui.glass.coui.MobileBarSurface
import com.xjtu.toolbox.ui.glass.coui.couiBackdrop
import com.xjtu.toolbox.ui.glass.coui.rememberCouiBackdrop

/** 用 COUI 的 [CouiBackdrop] 录下来的一页。 */
private class SampledPage(val backdrop: CouiBackdrop) : CouiPageBackdrop {
    override fun createBarBackdrop(): CouiGlassBarBackdrop = SampledBar(backdrop)
    override fun recordInto(modifier: Modifier): Modifier = modifier.couiBackdrop(backdrop)
    override fun setStaticSnapshot(enabled: Boolean) = backdrop.setSharedSnapshot(enabled)
    override fun setBase(color: Color) {
        backdrop.base = color
    }
}

/** 底栏的采样源；各页登记了自己的正文层时，只采那几层。 */
private class SampledBar(val backdrop: CouiBackdrop) : MobileBarRenderer {
    override fun recordInto(modifier: Modifier): Modifier = modifier.couiBackdrop(backdrop)
    override fun asPageBackdrop(): CouiPageBackdrop = SampledPage(backdrop)
    override fun samplePage(page: CouiPageBackdrop) {
        page.couiSource()?.let(backdrop::addSubstitute)
    }
    override fun stopSamplingPage(page: CouiPageBackdrop) {
        page.couiSource()?.let(backdrop::removeSubstitute)
    }
    override fun setBase(color: Color) {
        backdrop.base = color
    }

    @Composable
    override fun Surface(dark: Boolean, content: @Composable (MobileBarSurface) -> Unit) {
        CompositionLocalProvider(LocalCouiDarkTheme provides dark) {
            CouiBarSurface(backdrop, dark, draw = content)
        }
    }
}

/**
 * 每页自己建一份（[rememberPageGlass] 里顺带创建）；这台设备画不出玻璃时为 null。
 *
 * 包装对象必须记住：每次重组都新建的话，`rememberPageGlass` 里按它做键的登记会在页面重组后被撤掉，
 * 正文从此不再录进采样层，顶栏就没有模糊。
 */
@Composable
fun rememberCouiPageBackdrop(parent: CouiPageBackdrop? = null): CouiPageBackdrop? {
    if (!couiGlassBarSupported) return null
    val backdrop = rememberCouiBackdrop(parent = parent.couiSource())
    return remember(backdrop) { SampledPage(backdrop) }
}

/** 解回 COUI 自己的 [CouiBackdrop]，给直接用 COUI 组件的页面；null = 经典风格 / 没有采样源。 */
fun CouiPageBackdrop?.couiSource(): CouiBackdrop? = (this as? SampledPage)?.backdrop
