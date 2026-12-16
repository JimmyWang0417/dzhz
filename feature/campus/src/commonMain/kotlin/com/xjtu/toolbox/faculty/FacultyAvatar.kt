package com.xjtu.toolbox.faculty

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 教师照片的兜底画法：主题色底，中间放姓名首字。尺寸、形状由 [modifier] 给。 */
@Composable
fun InitialsFacultyPhoto(member: FacultyMember, modifier: Modifier) {
    val accent = MiuixTheme.colorScheme.primary
    val initial = member.name.trim().firstOrNull()?.toString() ?: "师"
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

/** 列表和详情共用 APK 的加载、裁剪和首字占位。照片由宿主读取。 */
@Composable
fun FacultyPhotoContent(
    member: FacultyMember,
    modifier: Modifier,
    url: String,
    cached: (String) -> ImageBitmap?,
    load: suspend (String) -> ImageBitmap?,
) {
    var bitmap by remember(url) { mutableStateOf(cached(url)) }
    LaunchedEffect(url) {
        if (url.isNotBlank() && bitmap == null) {
            bitmap = try {
                load(url)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }
    val photo = bitmap
    if (photo == null) {
        InitialsFacultyPhoto(member, modifier)
        return
    }
    Image(
        bitmap = photo,
        contentDescription = null,
        modifier = modifier.background(MiuixTheme.colorScheme.surfaceContainer),
        contentScale = ContentScale.Crop,
        alignment = Alignment.TopCenter,
    )
}
