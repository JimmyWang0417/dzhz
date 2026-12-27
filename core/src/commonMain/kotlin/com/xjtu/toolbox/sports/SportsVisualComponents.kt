package com.xjtu.toolbox.sports

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.motion.HeroMesh

@Composable
internal fun SportsHero(label: String, value: String, summary: String) {
    SolidCard(Modifier.fillMaxWidth()) {
Box {
        HeroMesh(base = AppCardColor, accent = DzhzTheme.colors.accent, modifier = Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(label, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
            Text(value, style = DzhzTheme.type.large, fontWeight = FontWeight.Bold)
            Text(summary, style = DzhzTheme.type.small)
        }
    }
}
}

@Composable
internal fun SportsSectionTitle(title: String) {
    Text(title, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = DzhzTheme.type.note,
        color = DzhzTheme.colors.muted, fontWeight = FontWeight.Medium)
}
