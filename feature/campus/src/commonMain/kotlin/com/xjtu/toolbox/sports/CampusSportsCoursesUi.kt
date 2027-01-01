package com.xjtu.toolbox.sports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.fitness.SportsCourseAction
import com.xjtu.toolbox.fitness.SportsCourseDetail
import com.xjtu.toolbox.fitness.SportsCourseList
import com.xjtu.toolbox.fitness.SportsCourses
import com.xjtu.toolbox.fitness.SportsField
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.theme.DzhzTheme

internal fun LazyListScope.sportsCourseFilters(
    termId: String,
    target: CampusSportsDest.Courses,
    controller: CampusSportsController,
) {
    val lists = SportsCourseList.entries
    item("course-tabs") {
        val s = CampusStrings.current
        SportsFilters(
            tabs = listOf(s.campusSportsCoursesTabMine, s.campusSportsCoursesTabAvailable, s.campusSportsCoursesTabNext, s.campusSportsCoursesTabFav),
            selectedTabIndex = lists.indexOf(target.list),
        ) {
            controller.open(target.copy(term = target.term.ifBlank { termId }, list = lists[it]), replace = true)
        }
    }
}

internal fun LazyListScope.sportsCoursesList(
    page: SportsCourses,
    target: CampusSportsDest.Courses,
    controller: CampusSportsController,
) {
    val s = CampusStrings.current
    if (page.items.isEmpty()) {
        item("courses-empty") { EmptyState(s.campusSportsCoursesEmpty) }
    } else {
        item("courses-sec") {
            SportsSectionTitle(
                when (target.list) {
                    SportsCourseList.MINE -> s.campusSportsCoursesSecMine
                    SportsCourseList.AVAILABLE -> s.campusSportsCoursesSecAvailable
                    SportsCourseList.NEXT_TERM -> s.campusSportsCoursesTabNext
                    SportsCourseList.FAVORITES -> s.campusSportsFavoriteCourse
                },
            )
        }
    }
    itemsIndexed(page.items, key = { index, row -> "${row.id}_$index" }) { _, row ->
        SportsChoice(
            title = row.name.ifBlank { s.campusSportsTitleCourses },
            summary = listOf(row.teacher, row.time, row.address, row.quota).filter { it.isNotBlank() }.joinToString("\n"),
            onClick = { controller.open(CampusSportsDest.Course(row.id, page.termId)) },
            enabled = row.id.isNotBlank() && !controller.busy,
        )
    }
}

internal fun LazyListScope.sportsCourseDetail(
    page: SportsCourseDetail,
    controller: CampusSportsController,
) {
    val s = CampusStrings.current
    val detailFields = page.fields.ifEmpty { listOf(SportsField(s.campusSportsCoursesFieldCourse, page.course.name)) }
    val groups = detailFields.groupBy {
        when (it.label) {
            "上课时间", "上课地点", "课程名额" -> s.campusSportsCoursesSecSchedule // l10n-ignore
            "课程介绍" -> s.campusSportsCoursesSecIntro // l10n-ignore
            else -> s.campusSportsCoursesSecInfo
        }
    }
    groups.forEach { (title, fields) ->
        item("course-group-$title") { SportsFields(fields, title) }
    }
    item("course-actions-title") { SportsSectionTitle(s.campusSportsCoursesSecActions) }
    item("course-actions") {
        SportsCard {
            if (page.canSubmit && page.buttonName.isNotBlank()) {
                PillButton(
                    text = page.buttonName,
                    onClick = { controller.confirmCourse(page, SportsCourseAction.ENROLLMENT) },
                    enabled = !controller.busy && !controller.writeUncertain,
                    modifier = Modifier.fillMaxWidth(),
                    primary = true,
                )
            }
            if (page.canFavorite) {
                PillButton(
                    text = if (page.favorite) s.campusSportsUnfavorite else s.campusSportsFavoriteCourse,
                    onClick = { controller.confirmCourse(page, SportsCourseAction.FAVORITE) },
                    enabled = !controller.busy && !controller.writeUncertain,
                    icon = if (page.favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ListRow(
                title = s.campusSportsTitleCourseScore,
                chevron = true,
                enabled = !controller.busy,
                contentPadding = PaddingValues(0.dp),
            ) {
                controller.open(CampusSportsDest.CourseScore(page.course.id, page.termId))
            }
        }
    }
}

@Composable
internal fun CampusSportsConfirmationDialog(controller: CampusSportsController) {
    val current = controller.confirmation
    var closing by remember(controller) { mutableStateOf<CampusSportsConfirmation?>(null) }
    if (current != null) SideEffect { closing = current }
    val selected = current ?: closing
    val s = CampusStrings.current
    val common = CommonStrings.current
    val favorite = selected?.action == SportsCourseAction.FAVORITE
    val title = when {
        selected == null -> null
        favorite -> if (selected.detail.favorite) s.campusSportsUnfavorite else s.campusSportsFavoriteCourse
        else -> selected.detail.buttonName
    }
    var passCode by remember(current) { mutableStateOf("") }
    RoundDialog(
        show = current != null,
        title = title,
        onDismissRequest = controller::dismissConfirmation,
        allowDismiss = !controller.busy,
        onClosed = { closing = null },
    ) {
        if (selected == null) return@RoundDialog
        Column(Modifier.fillMaxWidth().heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.weight(1f, fill = false).heightIn(max = 310.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(selected.detail.course.name)
                if (!favorite) {
                    Text(selected.detail.buttonDescription.ifBlank { s.campusSportsConfirmCourseFallback }, style = DzhzTheme.type.small)
                    if (selected.detail.requiresPassCode) {
                        TextField(
                            value = passCode,
                            onValueChange = { passCode = it },
                            label = s.campusSportsCoursePasscode,
                            singleLine = true,
                            enabled = !controller.busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                controller.confirmError?.let {
                    Text(it, color = DzhzTheme.colors.danger, style = DzhzTheme.type.small)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton(common.cancel, onClick = controller::dismissConfirmation, enabled = !controller.busy, modifier = Modifier.weight(1f))
                PillButton(
                    text = if (controller.busy) s.campusSportsSubmitting else common.confirm,
                    onClick = { controller.submit(passCode) },
                    enabled = current != null && !controller.busy && !controller.writeUncertain,
                    modifier = Modifier.weight(1f),
                    primary = true,
                )
            }
        }
    }
}
