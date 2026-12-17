package com.xjtu.toolbox.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.HeroMesh
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SportsHero(label: String, value: String, summary: String) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppCardColor)) {
        HeroMesh(base = AppCardColor, accent = MiuixTheme.colorScheme.primary, modifier = Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Text(value, style = MiuixTheme.textStyles.title1, fontWeight = FontWeight.Bold)
            Text(summary, style = MiuixTheme.textStyles.body2)
        }
    }
}

@Composable
internal fun SportsSectionTitle(title: String) {
    Text(title, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontWeight = FontWeight.Medium)
}
