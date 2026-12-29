package com.xjtu.toolbox.faculty

import com.xjtu.toolbox.campus.l10n.CampusStrings
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 教师照片的兜底画法：主题色底，中间放姓名首字。尺寸、形状由 [modifier] 给。 */
@Composable
fun InitialsFacultyPhoto(member: FacultyMember, modifier: Modifier) {
    val accent = DzhzTheme.colors.accent
    val initial = member.name.trim().firstOrNull()?.toString() ?: CampusStrings.current.facultyFallbackInitial
    BoxWithConstraints(
        modifier
            .background(
                Brush.verticalGradient(
                    listOf(accent.copy(alpha = 0.85f), accent.copy(alpha = 0.55f))
                )
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initial,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (minOf(maxWidth, maxHeight).value * 0.4f).sp,
        )
    }
}
