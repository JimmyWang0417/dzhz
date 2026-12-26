package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.layout.width
import com.xjtu.toolbox.error.isClosedNotice
import com.xjtu.toolbox.ui.skin.SkinArt
import com.xjtu.toolbox.ui.skin.SkinPicture
import com.xjtu.toolbox.ui.skin.SkinLoading
import com.xjtu.toolbox.ui.skin.AppSkins
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.Icon

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// 一块地方没有内容可看，只有四种原因：在加载（LoadingState）、是空的（EmptyState）、出错了（ErrorState）、
// 还没开放（ClosedState）。页面都用这四个，不自己拼图标和文字：主题的图、颜色、字号只在这里接。
// PageStateGuardTest 会拦住再写一套的。

/**
 * 整页的加载 / 出错 / 空状态外壳：放进一个能滚动的容器里占满一屏，
 * 外层的下拉刷新在这时照样能拉。
 */
@Composable
fun FullPageState(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    LazyColumn(modifier, contentPadding = contentPadding) {
        item { Box(Modifier.fillParentMaxSize(), content = content) }
    }
}

/**
 * 整块加载：形变加载器（用着主题就是主题的动画）+ 一行说明（[message] 为 null 时不要文字）。
 * 先等 150ms 再淡入：很快就回来的请求不会闪一下转圈。列表页首次加载用 [SkeletonList]；
 * 按钮里、列表底部那种小圈仍用 `CircularProgressIndicator`。
 */
@Composable
fun LoadingState(
    message: String? = DEFAULT_LOADING,
    modifier: Modifier = Modifier,
    /** 弹层、卡片里用：上下留白收紧。 */
    compact: Boolean = false,
) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(150)
        shown.animateTo(1f, tween(200))
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = statePadding(compact))
            .graphicsLayer { alpha = shown.value },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ThemedLoader()
            if (message != null) {
                Spacer(Modifier.height(if (compact) 10.dp else 16.dp))
                Text(
                    // 没说在加载什么时，主题可以换一句自己的；说了具体内容的不换
                    AppSkins.current?.copy?.loading?.takeIf { message == DEFAULT_LOADING } ?: message,
                    style = MiuixTheme.textStyles.body2,
                    color = stateTextColor(compact),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** 加载动画本身：主题带了就用主题的，没带是形变加载器。排版特别、放不进 [LoadingState] 的地方直接用它。 */
@Composable
fun ThemedLoader(modifier: Modifier = Modifier) {
    val loader = AppSkins.current?.loader
    if (loader != null) SkinLoading(loader, modifier) else MorphingLoader(modifier)
}

/**
 * 出错了（带重试按钮）。学校说的是「没开放、还没到时间」时，自动换成 [ClosedState]：那不是故障，重试也没用。
 *
 * @param retrying 为 true 时重试按钮换成加载圈且不可再点（重试已发出、结果还没回来），
 *   让调用方可以直接用 [retrying] 当「错误页仍然盖着」的依据——错误页在重试期间不撤，
 *   后面的 WebView 就不会在重载开始时先露出它自己的空白/原生错误页再被盖回去（#1056 审查）。
 */
@Composable
fun ErrorState(
    message: String,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Outlined.ErrorOutline,
    retrying: Boolean = false,
    /** 弹层、卡片里用：图小一号，上下留白收紧。 */
    compact: Boolean = false,
    /** 一句话说清是哪一步失败了，[message] 接着说原因。 */
    title: String? = null,
    secondaryAction: (@Composable () -> Unit)? = null,
) {
    if (isClosedNotice(message)) {
        ClosedState(message, modifier = modifier, compact = compact, onRefresh = onRetry, refreshing = retrying, action = secondaryAction)
        return
    }
    StateBlock(AppSkins.current?.error, icon, MiuixTheme.colorScheme.error, modifier, compact) {
        if (title != null) {
            StateTitle(title, compact)
            Spacer(Modifier.height(4.dp))
        }
        StateDetail(message, compact)
        if (onRetry != null) {
            Spacer(Modifier.height(if (compact) 12.dp else 16.dp))
            if (retrying) {
                CircularProgressIndicator(size = 24.dp, strokeWidth = 2.dp)
            } else {
                Button(onClick = onRetry, colors = ButtonDefaults.buttonColorsPrimary()) {
                    Text("重试", color = MiuixTheme.colorScheme.onPrimary)
                }
            }
        }
        if (secondaryAction != null) {
            Spacer(Modifier.height(8.dp))
            secondaryAction()
        }
    }
}

/**
 * 还没开放、不在办理时间。什么都没坏，所以不用红色，也不催人「重试」；知道什么时候开就写进 [message] 或 [subtitle]。
 * [onRefresh] 给没有下拉刷新的页面留一个低调的「刷新」。
 */
@Composable
fun ClosedState(
    message: String,
    subtitle: String = "",
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Outlined.Schedule,
    compact: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    refreshing: Boolean = false,
    action: (@Composable () -> Unit)? = null,
) {
    val skin = AppSkins.current
    StateBlock(skin?.closed ?: skin?.empty, icon, quietTint(), modifier, compact) {
        StateTitle(message, compact)
        StateSubtitle(subtitle, compact)
        if (onRefresh != null) {
            Spacer(Modifier.height(4.dp))
            if (refreshing) CircularProgressIndicator(size = 20.dp, strokeWidth = 2.dp) else TextLink(text = "刷新", onClick = onRefresh)
        }
        if (action != null) {
            Spacer(Modifier.height(8.dp))
            action()
        }
    }
}

/** 加载成功，但确实没有内容。 */
@Composable
fun EmptyState(
    title: String,
    subtitle: String = "",
    icon: ImageVector = Icons.Outlined.Inbox,
    modifier: Modifier = Modifier,
    /** 弹层、卡片里用：图小一号，上下留白收紧。 */
    compact: Boolean = false,
    action: (@Composable () -> Unit)? = null,
) {
    StateBlock(AppSkins.current?.empty, icon, quietTint(), modifier, compact) {
        StateTitle(title, compact)
        StateSubtitle(subtitle, compact)
        if (action != null) {
            Spacer(Modifier.height(8.dp))
            action()
        }
    }
}

/** 三种「没内容」共用的排版：上面一张图（主题的 [art]，没有就画 [icon]），下面是文字和按钮。 */
@Composable
private fun StateBlock(
    art: SkinArt?,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier,
    compact: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = statePadding(compact)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // 图的宽窄差很多（趴着的猫很扁、坐着的偏方），按高度和宽度一起限，几种状态看着才一样大
            if (art != null) SkinPicture(art, Modifier.width(artWidth(art.aspect, compact)))
            else Icon(icon, contentDescription = null, modifier = Modifier.size(if (compact) 36.dp else 48.dp), tint = tint)
            Spacer(Modifier.height(if (compact) 10.dp else 16.dp))
            content()
        }
    }
}

// 卡片和弹层有自己的底色。直接放在壁纸上的整页提示使用正文色，不再叠加透明度。
@Composable
private fun stateTextColor(compact: Boolean, opacity: Float = 1f): Color {
    val colors = MiuixTheme.colorScheme
    if (!compact && hasUserWallpaper) return colors.onSurface
    val ink = colors.onSurfaceVariantSummary
    return ink.copy(alpha = ink.alpha * opacity)
}

@Composable
private fun StateTitle(text: String, compact: Boolean) = Text(
    text,
    style = MiuixTheme.textStyles.subtitle,
    color = stateTextColor(compact),
    textAlign = TextAlign.Center,
    modifier = Modifier.padding(horizontal = 32.dp),
)

@Composable
private fun StateDetail(text: String, compact: Boolean) = Text(
    text,
    style = MiuixTheme.textStyles.body2,
    color = stateTextColor(compact),
    textAlign = TextAlign.Center,
    modifier = Modifier.padding(horizontal = 32.dp),
)

@Composable
private fun StateSubtitle(text: String, compact: Boolean) {
    if (text.isBlank()) return
    Spacer(Modifier.height(4.dp))
    Text(
        text,
        style = MiuixTheme.textStyles.footnote1,
        color = stateTextColor(compact, 0.7f),
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(horizontal = 32.dp)
    )
}

@Composable
private fun quietTint(): Color = MiuixTheme.colorScheme.onSurfaceVariantSummary.let { it.copy(alpha = it.alpha * 0.6f) }

private const val DEFAULT_LOADING = "正在加载…"

private fun statePadding(compact: Boolean): Dp = if (compact) 20.dp else 48.dp

/** 主题图多宽：最宽 118dp、最高 84dp，紧凑时按七成。 */
internal fun artWidth(aspect: Float, compact: Boolean): Dp = minOf(118f, 84f * aspect).let { if (compact) it * 0.7f else it }.dp
