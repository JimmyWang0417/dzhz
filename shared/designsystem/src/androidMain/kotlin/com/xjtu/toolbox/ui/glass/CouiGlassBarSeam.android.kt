package com.xjtu.toolbox.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.ui.glass.coui.CouiBackdrop
import com.xjtu.toolbox.ui.glass.coui.LocalCouiDarkTheme
import com.xjtu.toolbox.ui.glass.coui.AndroidBarSurface
import com.xjtu.toolbox.ui.glass.coui.MobileBarRenderer
import com.xjtu.toolbox.ui.glass.coui.MobileBarSurface
import com.xjtu.toolbox.ui.glass.coui.couiBackdrop

actual fun couiGlassBarPlatformSupported(): Boolean = true

internal class AndroidCouiBackdrop(val backdrop: CouiBackdrop) : MobileBarRenderer {
    override fun recordInto(modifier: Modifier): Modifier = modifier.couiBackdrop(backdrop)
    override fun asPageBackdrop(): CouiPageBackdrop = AndroidCouiPageBackdrop(backdrop)
    override fun samplePage(page: CouiPageBackdrop) {
        (page as? AndroidCouiPageBackdrop)?.let { backdrop.addSubstitute(it.backdrop) }
    }
    override fun setBase(color: androidx.compose.ui.graphics.Color) {
        backdrop.base = color
    }
    override fun stopSamplingPage(page: CouiPageBackdrop) {
        (page as? AndroidCouiPageBackdrop)?.let { backdrop.removeSubstitute(it.backdrop) }
    }

    @Composable
    override fun Surface(orb: GlassBarAccessory, paired: Boolean, dark: Boolean, content: @Composable (MobileBarSurface) -> Unit) {
        CompositionLocalProvider(LocalCouiDarkTheme provides dark) {
            AndroidBarSurface(backdrop, paired, dark, orb, draw = content)
        }
    }
}
