package com.xjtu.toolbox.lms

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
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
import com.xjtu.toolbox.lms.l10n.LmsStrings
import com.xjtu.toolbox.lms.l10n.LmsStringsTable
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.glass.GlassIconMenu
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.overlay.RoundSheet

/** 思源学堂的附加功能：各页顶栏菜单里一项，点开是一张只放这一个功能的半屏页。 */
internal enum class LmsExtra(val icon: ImageVector) {
    RECENT_COURSES(Icons.Default.History),
    ATTENDANCE(Icons.Default.HowToReg),
    INTERACTION(Icons.Default.QuestionAnswer),
    STUDY_STATS(Icons.Default.BarChart),
    AI_ASSISTANT(Icons.Default.AutoAwesome),
    KNOWLEDGE(Icons.Default.Hub),
    CORRECTIONS(Icons.Default.EditNote),
    QUIZZES(Icons.Default.Quiz),
    UNPLAYED(Icons.Default.Timelapse),
    ;

    fun title(strings: LmsStringsTable): String = when (this) {
        RECENT_COURSES -> strings.extraRecentCourses
        ATTENDANCE -> strings.extraAttendance
        INTERACTION -> strings.extraInteraction
        STUDY_STATS -> strings.extraStudyStats
        AI_ASSISTANT -> strings.extraAiAssistant
        KNOWLEDGE -> strings.extraKnowledge
        CORRECTIONS -> strings.extraCorrections
        QUIZZES -> strings.extraQuizzes
        UNPLAYED -> strings.extraUnplayed
    }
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

/** 课件小测可关联到具体附件。没有可引用附件的资料页不显示菜单。 */
internal fun activityExtras(source: LmsSource, activity: LmsActivity): List<LmsExtra> = when {
    !source.supportsLearningRecords || activity.id <= 0 -> emptyList()
    activity.type == LmsActivityType.ONLINE_VIDEO -> listOf(LmsExtra.QUIZZES, LmsExtra.UNPLAYED)
    activity.type == LmsActivityType.LESSON -> listOf(LmsExtra.QUIZZES)
    activity.type == LmsActivityType.MATERIAL && activity.uploads.any { it.referenceId > 0 } -> listOf(LmsExtra.QUIZZES)
    else -> emptyList()
}

/** 顶栏的「更多功能」菜单；没有可用的功能时不出现，[enabled] 为 false 时按钮留在原位但不响应。 */
@Composable
internal fun LmsExtrasMenu(extras: List<LmsExtra>, enabled: Boolean = true, onOpen: (LmsExtra) -> Unit) {
    if (extras.isEmpty()) return
    val strings = LmsStrings.current
    if (!enabled) {
        GlassToolbarActionButton(enabled = false, onClick = {}) {
            Icon(Icons.Default.MoreVert, contentDescription = strings.moreFeatures)
        }
        return
    }
    var expanded by remember { mutableStateOf(false) }
    Box {
        GlassIconMenu(
            expanded = expanded,
            onExpandedChange = { expanded = it },
            icon = { Icon(Icons.Default.MoreVert, contentDescription = strings.moreFeatures, tint = DzhzTheme.colors.ink) },
        ) {
            extras.forEach { extra -> option(extra.title(strings), icon = extra.icon) { onOpen(extra) } }
        }
    }
}

/**
 * 附加功能的半屏页，写在 `PageScaffold` 的内容里。打开时才组合 [content]（也就是才请求），
 * 关掉再开会重新读取。
 */
@Composable
internal fun LmsExtraSheet(extra: LmsExtra?, onDismiss: () -> Unit, content: @Composable (LmsExtra) -> Unit) {
    val strings = LmsStrings.current
    RoundSheet(extra, onDismiss, title = { it.title(strings) }) { shown ->
        Column(
            Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 560.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            key(shown) { content(shown) }
        }
    }
}

/** 半屏页底部的操作按钮。 */
@Composable
internal fun ExtraAction(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = PillButton(text, onClick, modifier)
