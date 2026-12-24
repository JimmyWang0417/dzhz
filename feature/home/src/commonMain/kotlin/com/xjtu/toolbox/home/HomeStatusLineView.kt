package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.input.appSinkFeedback
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.ui.components.AppDropdownMenu
import com.xjtu.toolbox.ui.components.MenuMorph
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val StatusGreen = Color(0xFF2E7D32)
private val StatusBlue = Color(0xFF1E88E5)

// 深色头图上用的亮一档
private val StatusGreenBright = Color(0xFF5BD08A)
private val StatusBlueBright = Color(0xFF7CC0FF)
private val StatusRedBright = Color(0xFFFF9E8F)

/** 后台刷新时代替圆点的小圈；只在刷新时组合，平时不跑动画。 */
@Composable
private fun StatusSpinner(color: Color) {
    val angle = rememberInfiniteTransition(label = "homeBusy").animateFloat(
        0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "homeBusyAngle",
    )
    Canvas(Modifier.size(9.dp)) {
        val stroke = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round)
        inset(stroke.width / 2f) {
            drawCircle(color, alpha = 0.25f, style = stroke)
            drawArc(color, angle.value - 90f, 110f, useCenter = false, style = stroke)
        }
    }
}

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
    val colors = MiuixTheme.colorScheme
    val muted = colors.onSurfaceVariantSummary
    val tint = when (status.tone) {
        HomeTone.ACCENT -> if (bright) StatusBlueBright else StatusBlue
        HomeTone.ALERT -> if (bright) StatusRedBright else colors.error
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
            if (busy) StatusSpinner(tint) else Box(Modifier.size(6.dp).clip(CircleShape).background(tint))
            Spacer(Modifier.width(5.dp))
            Text(
                status.label,
                fontSize = 12.sp,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(Icons.Default.ChevronRight, contentDescription = "查看子系统连接状态", tint = ink, modifier = Modifier.size(13.dp))
        }
        AppDropdownMenu(expanded = open, onDismissRequest = { open = false }, morph = MenuMorph.FromRow) {
            status.subsystems.forEach { subsystem ->
                val rowTint = if (subsystem.ready) StatusGreen else muted
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (subsystem.ready) Icons.Default.CheckCircle else Icons.Default.RemoveCircleOutline,
                        contentDescription = null,
                        tint = rowTint,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(subsystem.label, style = MiuixTheme.textStyles.body2, color = colors.onSurface, maxLines = 1, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(16.dp))
                    Text(if (subsystem.ready) "已连接" else "未登录", style = MiuixTheme.textStyles.footnote1, color = rowTint, maxLines = 1)
                }
            }
        }
    }
}
