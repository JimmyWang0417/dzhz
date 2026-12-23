package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.layout.width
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
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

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
 * 整页加载：形变加载器 + 一行说明（[message] 为 null 时不要文字）。
 * 先等 150ms 再淡入：很快就回来的请求不会闪一下转圈。列表页首次加载用 [SkeletonList]。
 */
@Composable
fun LoadingState(
    message: String? = "正在加载…",
    modifier: Modifier = Modifier
) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(150)
        shown.animateTo(1f, tween(200))
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp)
            .graphicsLayer { alpha = shown.value },
        contentAlignment = Alignment.Center
    ) {
        val ink = MiuixTheme.colorScheme.onSurfaceVariantSummary
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val loader = AppSkins.current?.loader
            if (loader != null) SkinLoading(loader) else MorphingLoader()
            if (message != null) {
                Spacer(Modifier.height(16.dp))
                Text(
                    message,
                    style = MiuixTheme.textStyles.body2,
                    color = ink
                )
            }
        }
    }
}

/**
 * 统一错误状态组件（带重试按钮）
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
    secondaryAction: (@Composable () -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) {
        val ink = MiuixTheme.colorScheme.onSurfaceVariantSummary
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MiuixTheme.colorScheme.error
            )
            Spacer(Modifier.height(16.dp))
            Text(
                message,
                style = MiuixTheme.textStyles.body2,
                color = ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp)
            )
            if (onRetry != null) {
                Spacer(Modifier.height(16.dp))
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
}

/**
 * 统一空状态组件
 */
@Composable
fun EmptyState(
    title: String,
    subtitle: String = "",
    icon: ImageVector = Icons.Outlined.Inbox,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) {
        val ink = MiuixTheme.colorScheme.onSurfaceVariantSummary
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val art = AppSkins.current?.empty
            if (art != null) SkinPicture(art, Modifier.width(118.dp)) else Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = ink.copy(alpha = ink.alpha * 0.6f)
            )
            Spacer(Modifier.height(16.dp))
            Text(
                title,
                style = MiuixTheme.textStyles.subtitle,
                color = ink
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    subtitle,
                    style = MiuixTheme.textStyles.footnote1,
                    color = ink.copy(alpha = ink.alpha * 0.7f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
            }
        }
    }
}
