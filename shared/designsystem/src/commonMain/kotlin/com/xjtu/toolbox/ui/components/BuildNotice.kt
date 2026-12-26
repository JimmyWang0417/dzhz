package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.settings.BuildNotices
import com.xjtu.toolbox.ui.theme.AppCorner
import com.xjtu.toolbox.ui.theme.SemanticColors
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

val LocalBuildNotices = staticCompositionLocalOf { BuildNotices() }

@Composable
fun BuildNotice(text: String?, modifier: Modifier = Modifier) {
    if (text == null) return
    val warning = SemanticColors.current.warning
    Text(
        text = text,
        style = MiuixTheme.textStyles.body2,
        color = warning.foreground,
        modifier = modifier.fillMaxWidth()
            .background(warning.container, RoundedCornerShape(AppCorner.Inset))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}
