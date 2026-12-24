package com.xjtu.toolbox.lms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HowToReg
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QuestionAnswer
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material.icons.filled.Timelapse
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.glass.CouiIconMenu
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 思源学堂的附加功能：各页顶栏菜单里一项，点开是一张只放这一个功能的半屏页。 */
internal enum class LmsExtra(val title: String, val icon: ImageVector) {
    RECENT_COURSES("最近访问的课程", Icons.Default.History),
    ATTENDANCE("课堂签到", Icons.Default.HowToReg),
    INTERACTION("课堂互动", Icons.Default.QuestionAnswer),
    STUDY_STATS("学习统计", Icons.Default.BarChart),
    AI_ASSISTANT("AI 助手", Icons.Default.AutoAwesome),
    KNOWLEDGE("知识图谱", Icons.Default.Hub),
    CORRECTIONS("我的错题本", Icons.Default.EditNote),
    QUIZZES("课件小测", Icons.Default.Quiz),
    UNPLAYED("未看片段", Icons.Default.Timelapse),
}

/** 课程页能用的附加功能，本端没接的不列。 */
internal fun courseExtras(source: LmsSource, courseId: Int): List<LmsExtra> = if (courseId <= 0) emptyList() else buildList {
    if (source.classroom != null) {
        add(LmsExtra.ATTENDANCE)
        add(LmsExtra.INTERACTION)
    }
    if (source.studyStats != null) add(LmsExtra.STUDY_STATS)
    if (source.courseTools != null) {
        add(LmsExtra.AI_ASSISTANT)
        add(LmsExtra.KNOWLEDGE)
        add(LmsExtra.CORRECTIONS)
    }
}

/** 活动详情页能用的附加功能：只有录播和在线视频有。 */
internal fun activityExtras(source: LmsSource, activity: LmsActivity): List<LmsExtra> = when {
    !source.supportsLearningRecords || activity.id <= 0 -> emptyList()
    activity.type == LmsActivityType.ONLINE_VIDEO -> listOf(LmsExtra.QUIZZES, LmsExtra.UNPLAYED)
    activity.type == LmsActivityType.LESSON -> listOf(LmsExtra.QUIZZES)
    else -> emptyList()
}

/** 顶栏的「更多功能」菜单；没有可用的功能时不出现，[enabled] 为 false 时按钮留在原位但不响应。 */
@Composable
internal fun LmsExtrasMenu(extras: List<LmsExtra>, enabled: Boolean = true, onOpen: (LmsExtra) -> Unit) {
    if (extras.isEmpty()) return
    if (!enabled) {
        CouiToolbarActionButton(enabled = false, onClick = {}) {
            Icon(Icons.Default.MoreVert, contentDescription = "更多功能")
        }
        return
    }
    var expanded by remember { mutableStateOf(false) }
    Box {
        CouiIconMenu(
            expanded = expanded,
            onExpandedChange = { expanded = it },
            icon = { Icon(Icons.Default.MoreVert, contentDescription = "更多功能", tint = MiuixTheme.colorScheme.onSurface) },
        ) {
            extras.forEach { extra -> option(extra.title, icon = extra.icon) { onOpen(extra) } }
        }
    }
}

/**
 * 附加功能的半屏页，写在 `PageScaffold` 的内容里。打开时才组合 [content]（也就是才请求），
 * 关掉再开会重新读取。
 */
@Composable
internal fun LmsExtraSheet(extra: LmsExtra?, onDismiss: () -> Unit, content: @Composable (LmsExtra) -> Unit) {
    // 收起动画期间还要画着刚才那一项
    var shown by remember { mutableStateOf(extra) }
    if (extra != null) shown = extra
    OverlayBottomSheet(
        show = extra != null,
        title = shown?.title,
        // 里面是卡片，垫 surface 底色才分得出边界
        backgroundColor = MiuixTheme.colorScheme.surface,
        onDismissRequest = onDismiss,
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 560.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            shown?.let { key(it) { content(it) } }
        }
    }
}

/** 半屏页底部的操作按钮：默认底色和弹窗底色分不开，换成卡片色。 */
@Composable
internal fun ExtraAction(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    TextButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(color = AppCardColor),
    )
}
