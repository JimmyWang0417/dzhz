package com.xjtu.toolbox.lms

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SharedTransitionScope.OverlayClip
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Biotech
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.Engineering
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
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon

/*
 * 思源里的「一镜到底」：课程卡的色带飞成课程页顶上的大色带，活动卡长成活动详情的信息卡。
 * 共享过渡的作用域由 LmsScreen 的 AnimatedContent 提供；拿不到（桌面端单页、预览）就什么都不做。
 */

@OptIn(ExperimentalSharedTransitionApi::class)
internal val LocalLmsSharedScope = compositionLocalOf<SharedTransitionScope?> { null }
internal val LocalLmsPageScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** 一对元素共用的键：课程色带、活动卡。 */
internal fun courseHeroKey(courseId: Int) = "lms-course-hero-$courseId"
internal fun activityCardKey(activityId: Int) = "lms-activity-$activityId"

/**
 * 两页之间同一块东西：外框从这边的位置、大小长到那边，内容交叉淡化（容器变形）。
 * [shape] 是飞行途中的裁切形状，两端圆角不同也会顺着过渡。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.lmsShared(key: String, shape: Shape): Modifier {
    val shared = LocalLmsSharedScope.current ?: return this
    val page = LocalLmsPageScope.current ?: return this
    return with(shared) {
        this@lmsShared.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = page,
            clipInOverlayDuringTransition = OverlayClip(shape),
        )
    }
}

/** 课程色带：课程色渐变、学科图标、倾斜的大水印和两团按课名生成的光斑——每门课都不一样。 */
@Composable
internal fun CourseBand(
    course: LmsCourseSummary,
    height: Dp,
    shape: Shape,
    modifier: Modifier = Modifier,
    glyphSize: Dp = 34.dp,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val accent = lmsAccent(course)
    val glyph = remember(course.name) { courseGlyph(course.name) }
    val seed = remember(course.name) { course.name.fold(17) { h, c -> h * 31 + c.code } }
    Box(
        modifier
            .lmsShared(courseHeroKey(course.id), shape)
            .clip(shape)
            .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.32f), accent.copy(alpha = 0.10f)))),
    ) {
        // 光斑：位置按课名定，同一门课每次一样
        Canvas(Modifier.fillMaxSize()) {
            fun unit(shift: Int) = ((seed ushr shift) and 0xFF) / 255f
            drawCircle(accent.copy(alpha = 0.14f), radius = size.height * (0.55f + unit(3) * 0.3f),
                center = Offset(size.width * (0.45f + unit(11) * 0.35f), size.height * (unit(19) * 0.9f)))
            drawCircle(Color.White.copy(alpha = 0.10f), radius = size.height * (0.35f + unit(7) * 0.25f),
                center = Offset(size.width * (0.1f + unit(23) * 0.4f), size.height * (0.6f + unit(15) * 0.5f)))
        }
        // 水印：放大、倾斜、很淡，压在右下角
        Icon(
            glyph, null, tint = accent.copy(alpha = 0.16f),
            modifier = Modifier.align(Alignment.BottomEnd).offset(x = height * 0.12f, y = height * 0.22f)
                .size(height * 1.25f).rotate(-14f),
        )
        Box(
            Modifier.align(Alignment.TopStart).offset(14.dp, 12.dp).size(glyphSize + 14.dp)
                .clip(RoundedCornerShape(12.dp)).background(accent),
            contentAlignment = Alignment.Center,
        ) { Icon(glyph, null, tint = Color.White, modifier = Modifier.size(glyphSize * 0.62f)) }
        content()
    }
}

/** 按课名里的关键词配一个学科图标；认不出的用书本。 */
internal fun courseGlyph(name: String): ImageVector {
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
