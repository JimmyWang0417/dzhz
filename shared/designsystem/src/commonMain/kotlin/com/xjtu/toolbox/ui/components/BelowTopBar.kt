package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.github.dzhz.ui.glass.LocalGlassScrollReporter
import io.github.dzhz.ui.glass.ReportScrollOffset

/**
 * 整块都排在顶栏下面、滚动时也到不了顶栏后面的正文（顶上有不随列表滚动的搜索框或提示）。
 * 顶栏不起雾，里面的列表不再各自上报位置。
 */
@Composable
fun BelowTopBar(content: @Composable () -> Unit) {
    ReportScrollOffset({ -1f })
    CompositionLocalProvider(LocalGlassScrollReporter provides null, content = content)
}
