package com.xjtu.toolbox.schedule

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Biotech
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.HistoryEdu
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Translate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.overlay.rememberMorphSharedText
import com.xjtu.toolbox.ui.theme.readableOn
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/*
 * 课程详情顶上的色块：课格点开后自己长成的那一块（见 MorphSheet）。
 * 做法同思源学堂的课程色带（课程色渐变、学科图标、倾斜的大水印、按课名定位的光斑），
 * 只是这里用课格本身的实色：课格是实色白字，长大以后还是同一种颜色、同一种字色，一眼认得出是它。
 */

/** 色块的底：不透明（收起到课格那一端前它盖着课格的底）。块在长大时按此刻的大小重排，渐变、光斑、水印跟着走。 */
@Composable
internal fun BoxScope.CourseDetailHeaderBackground(courseName: String, color: Color, glyph: ImageVector) {
    val seed = remember(courseName) { courseName.fold(17) { h, c -> h * 31 + c.code } }
    val ink = readableOn(color, preferred = Color.White)
    val deep = lerp(color, Color.Black, 0.22f)
    Box(
        Modifier
            .matchParentSize()
            .background(Brush.linearGradient(listOf(color, deep))),
    ) {
        // 光斑：位置按课名定，同一门课每次一样
        Canvas(Modifier.matchParentSize()) {
            fun unit(shift: Int) = ((seed ushr shift) and 0xFF) / 255f
            drawCircle(
                Color.White.copy(alpha = 0.12f),
                radius = size.height * (0.5f + unit(3) * 0.3f),
                center = Offset(size.width * (0.45f + unit(11) * 0.35f), size.height * (unit(19) * 0.9f)),
            )
            drawCircle(
                deep.copy(alpha = 0.35f),
                radius = size.height * (0.35f + unit(7) * 0.25f),
                center = Offset(size.width * (0.1f + unit(23) * 0.4f), size.height * (0.7f + unit(15) * 0.5f)),
            )
        }
        // 水印：放大、倾斜、很淡，压在右下角
        Icon(
            glyph, null, tint = ink.copy(alpha = 0.14f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 16.dp, y = 28.dp)
                .size(132.dp)
                .rotate(-14f),
        )
    }
}

/** 色块上的内容（透明底）：学科图标、换色按钮、课名、学分 · 课程性质。 */
@Composable
internal fun CourseDetailHeader(
    courseName: String,
    subtitle: String?,
    color: Color,
    glyph: ImageVector,
    /** 能不能换颜色（按课名存色的端才能），能的话右上角给一颗换色按钮，代替原来那颗色点。 */
    canPickColor: Boolean,
    onPickColor: () -> Unit,
) {
    DetailHeader(courseName, subtitle, color, glyph) {
        if (canPickColor) {
            val ink = readableOn(color, preferred = Color.White)
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(ink.copy(alpha = 0.16f))
                    .clickable(role = Role.Button, onClickLabel = "换颜色", onClick = onPickColor)
                    .semantics { contentDescription = "课程颜色" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Palette, null, tint = ink, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * 详情色块上的内容（透明底），课程、考试共用：左上学科图标，右上 [trailing]，下面标题和一行副标题。
 * 标题和点开它的元素里的那一行是同一行字：变形途中从那边的位置和字号一路过来（见 MorphSheet）。
 */
@Composable
internal fun DetailHeader(
    title: String,
    subtitle: String?,
    color: Color,
    glyph: ImageVector,
    trailing: @Composable () -> Unit = {},
) {
    val ink = readableOn(color, preferred = Color.White)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 112.dp)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(ink.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(glyph, null, tint = ink, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.weight(1f))
            trailing()
        }
        Spacer(Modifier.height(14.dp))
        val sharedName = rememberMorphSharedText()
        Text(
            title,
            modifier = sharedName.modifier,
            style = MiuixTheme.textStyles.headline2,
            fontWeight = FontWeight.Bold,
            color = ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = sharedName.onTextLayout,
        )
        if (subtitle != null) {
            Spacer(Modifier.height(3.dp))
            Text(
                subtitle,
                style = MiuixTheme.textStyles.footnote1,
                color = ink.copy(alpha = 0.82f),
            )
        }
    }
}

/** 按课名里的关键词配一个学科图标；日程用日历，认不出的用书本。 */
internal fun courseHeaderGlyph(name: String, agenda: Boolean): ImageVector {
    if (agenda) return Icons.Default.Event
    fun has(vararg words: String) = words.any { it in name }
    return when {
        has("体育", "篮球", "足球", "排球", "羽毛球", "乒乓", "游泳", "太极", "健身", "武术", "网球") -> Icons.Default.FitnessCenter
        has("军事", "军训", "国防") -> Icons.Default.Shield
        has("马克思", "毛泽东", "习近平", "思想", "政治", "近现代史", "形势与政策", "法治", "道德") -> Icons.Default.AccountBalance
        has("心理") -> Icons.Default.Psychology
        has("英语", "英文", "日语", "德语", "法语", "俄语", "外语", "翻译", "写作", "口语", "听说", "语言") -> Icons.Default.Translate
        has("程序", "编程", "计算机", "软件", "算法", "数据结构", "人工智能", "机器学习", "Python", "Java", "C语言", "C++", "网络", "数据库", "操作系统") -> Icons.Default.Code
        has("电路", "电子", "信号", "通信", "单片机", "嵌入式", "数电", "模电", "集成", "微机", "电力", "电机") -> Icons.Default.Memory
        has("数学", "微积分", "代数", "几何", "概率", "统计", "数值", "离散", "复变", "方程", "数理", "高数", "分析") -> Icons.Default.Functions
        has("物理", "力学", "光学", "电磁", "热学", "量子") -> Icons.Default.Science
        has("化学", "生物", "医学", "生理", "药", "基因", "细胞", "解剖") -> Icons.Default.Biotech
        has("机械", "制图", "材料", "制造", "工程", "热工", "流体") -> Icons.Default.Engineering
        has("经济", "金融", "管理", "会计", "财务", "市场", "营销") -> Icons.AutoMirrored.Filled.TrendingUp
        has("音乐", "声乐", "合唱") -> Icons.Default.MusicNote
        has("美术", "艺术", "设计", "绘画", "书法", "摄影") -> Icons.Default.Palette
        has("历史", "文学", "哲学", "文化", "诗", "国学", "史") -> Icons.Default.HistoryEdu
        has("实验", "实践", "实习", "课程设计", "创新", "训练") -> Icons.Default.Construction
        else -> Icons.AutoMirrored.Filled.MenuBook
    }
}
