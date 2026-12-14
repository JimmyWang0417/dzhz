package com.xjtu.toolbox.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.ui.glass.coui.CouiBackdrop
import com.xjtu.toolbox.ui.glass.coui.LocalCouiDarkTheme
import com.xjtu.toolbox.ui.glass.coui.NavigationBar
import com.xjtu.toolbox.ui.glass.coui.couiBackdrop
import com.xjtu.toolbox.ui.glass.coui.rememberCouiBackdrop
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme

actual fun couiGlassBarPlatformSupported(): Boolean = true

private class AndroidCouiBackdrop(val backdrop: CouiBackdrop) : CouiGlassBarBackdrop {
    override fun recordInto(modifier: Modifier): Modifier = modifier.couiBackdrop(backdrop)
    override fun asPageBackdrop(): CouiPageBackdrop = AndroidCouiPageBackdrop(backdrop)
    override fun samplePage(page: CouiPageBackdrop) {
        (page as? AndroidCouiPageBackdrop)?.let { backdrop.addSubstitute(it.backdrop) }
    }
    override fun setPageBase(color: androidx.compose.ui.graphics.Color) {
        backdrop.substituteBase = color
    }
    override fun stopSamplingPage(page: CouiPageBackdrop) {
        (page as? AndroidCouiPageBackdrop)?.let { backdrop.removeSubstitute(it.backdrop) }
    }
}

@Composable
actual fun rememberCouiGlassBarBackdrop(): CouiGlassBarBackdrop? {
    val backdrop = rememberCouiBackdrop()
    return remember(backdrop) { AndroidCouiBackdrop(backdrop) }
}

/** COUI-Kit `NavigationBar` 的移植；有 [accessory] 时胶囊右边多一颗圆形玻璃主体，走双主体融球。 */
@Composable
actual fun CouiGlassBottomBar(
    backdrop: CouiGlassBarBackdrop,
    tabs: List<GlassTab>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier,
    accessory: (@Composable () -> Unit)?,
) {
    // COUI 的宿主接法：App 有独立深浅开关时，在同一作用域提供实际的 darkTheme
    CompositionLocalProvider(LocalCouiDarkTheme provides LocalIsDarkTheme.current) {
        NavigationBar(
            modifier = modifier,
            backdrop = (backdrop as AndroidCouiBackdrop).backdrop,
            itemCount = tabs.size,
            selectedIndex = selectedIndex,
            accessory = accessory,
            itemContent = { index, selected -> tabs[index].content(this, selected) },
            onSelection = onTabSelected,
        )
    }
}
