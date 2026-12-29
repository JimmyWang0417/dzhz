package com.xjtu.toolbox.home

import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.input.appSinkFeedback
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.l10n.HomeStrings
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.overlay.MenuMorph

private val StatusGreen = Color(0xFF2E7D32)
private val StatusBlue = Color(0xFF1E88E5)

// 深色头图上用的亮一档
private val StatusGreenBright = Color(0xFF5BD08A)
private val StatusBlueBright = Color(0xFF7CC0FF)
private val StatusRedBright = Color(0xFFFF9E8F)

/** 问候语下面那行网络状态：点开就地展开各子系统的连接情况。 */
@Composable
internal fun HeroStatusLine(
    status: HomeStatusLine,
    ink: Color,
    modifier: Modifier = Modifier,
    bright: Boolean = false,
    /** 首页还在后台刷新：圆点换成转圈。 */
    busy: Boolean = false,
    touchable: Boolean = true,
) {
    val strings = HomeStrings.current
    val colors = DzhzTheme.colors
    val muted = colors.muted
    val tint = when (status.tone) {
        HomeTone.ACCENT -> if (bright) StatusBlueBright else StatusBlue
        HomeTone.ALERT -> if (bright) StatusRedBright else colors.danger
        HomeTone.NORMAL -> if (bright) StatusGreenBright else StatusGreen
        HomeTone.MUTED -> ink
    }
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            if (!touchable) Modifier else Modifier.clickable(
                enabled = status.subsystems.isNotEmpty(),
                interactionSource = remember { MutableInteractionSource() },
                indication = appSinkFeedback(),
                onClick = { open = true },
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) LoadingArc(size = 9.dp, color = tint) else Dot(tint, size = 6.dp)
            Spacer(Modifier.width(5.dp))
            Text(
                status.label,
                fontSize = TextSizes.Note,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(Icons.Default.ChevronRight, contentDescription = strings.statusLineA11y, tint = ink, modifier = Modifier.size(13.dp))
        }
        AppDropdownMenu(expanded = open, onDismissRequest = { open = false }, morph = MenuMorph.FromRow) {
            status.subsystems.forEach { subsystem ->
                fact(
                    subsystem.label, if (subsystem.ready) strings.statusConnected else strings.statusNotSignedIn,
                    if (subsystem.ready) Icons.Default.CheckCircle else Icons.Default.RemoveCircleOutline,
                    if (subsystem.ready) StatusGreen else muted,
                )
            }
        }
    }
}
