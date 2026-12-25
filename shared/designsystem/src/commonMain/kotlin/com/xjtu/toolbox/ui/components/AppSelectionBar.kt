package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.LocalGlassStyle
import com.xjtu.toolbox.ui.glass.LocalTabBottomPadding
import com.xjtu.toolbox.ui.glass.coui.CouiFloatingToolbar
import com.xjtu.toolbox.ui.glass.coui.CouiFloatingToolbarDefaults
import com.xjtu.toolbox.ui.glass.coui.CouiToolbarItem
import com.xjtu.toolbox.ui.glass.couiSource
import com.xjtu.toolbox.ui.glass.rememberCouiPageBackdrop
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 操作条里的一颗按钮，见 [CouiToolbarItem]。 */
typealias SelectionAction<T> = CouiToolbarItem<T>

/** 操作条连上下边距占的高度，显示时列表底部多让这么多。 */
private val BarReserve = CouiFloatingToolbarDefaults.height + 32.dp

/** 收起动画最多演这么久，之后整条撤掉，不再白录一层背景。 */
private const val ExitMillis = 900L

/**
 * 多选页面的外壳：[selecting] 为真时底部弹出一条胶囊，放「已选几项」和对选中内容的操作。
 *
 * - [actions] 变了图标弹进弹出；窄屏放不下的自动收进「更多」。做不了的传 `enabled = false`，不要临时拿掉。
 * - [content] 里的列表按 `tabContentPadding` 留底，操作条出来时会自动多让一截。
 */
@Composable
fun <T : Any> AppSelectionBarHost(
    selecting: Boolean,
    status: String?,
    actions: List<SelectionAction<T>>,
    onAction: (T) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val outer = LocalTabBottomPadding.current
    // 操作条采它底下的列表，不能采把自己也录进去的那一层，所以自己录一份
    val page = if (LocalGlassStyle.current) rememberCouiPageBackdrop(LocalWallpaperBackdrop.current) else null
    val surface = MiuixTheme.colorScheme.surface
    if (page != null && LocalWallpaperBackdrop.current == null) SideEffect { page.setBase(surface) }
    var composed by remember { mutableStateOf(selecting) }
    var visible by remember { mutableStateOf(selecting) }
    LaunchedEffect(selecting) {
        // 先组合出来再显示，才有弹出来的过程
        if (selecting && !composed) {
            composed = true
            // 第一帧才组合出来，第二帧开始弹；同一帧里两样一起变就没有过程了
            repeat(2) { withFrameNanos { } }
        }
        visible = selecting
        if (!selecting && composed) {
            delay(ExitMillis)
            composed = false
        }
    }
    Box(modifier) {
        Box(page?.recordInto(Modifier) ?: Modifier) {
            CompositionLocalProvider(LocalTabBottomPadding provides if (selecting) outer + BarReserve else outer, content = content)
        }
        if (composed) CouiFloatingToolbar(
            items = actions,
            onItemClick = onAction,
            visible = visible,
            backdrop = page.couiSource(),
            status = status,
            dark = LocalIsDarkTheme.current,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                .padding(bottom = outer).padding(vertical = 16.dp).reportBottomDock(visible),
        )
    }
}
