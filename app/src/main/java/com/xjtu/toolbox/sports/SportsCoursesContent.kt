package com.xjtu.toolbox.sports

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.lists.ListRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.fitness.*
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.controls.PillButton
import com.xjtu.toolbox.app.l10n.AppStrings

internal fun LazyListScope.sportsCourseFilters(termId: String, target: SportsDestination.Courses, vm: CampusSportsViewModel) {
    val lists = SportsCourseList.entries
    item("course-tabs") {
        SportsFilters(
            tabs = listOf(AppStrings.current.sportsCoursesTabMine, AppStrings.current.sportsCoursesTabAvailable, AppStrings.current.sportsCoursesTabNext, AppStrings.current.sportsCoursesTabFav),
            selectedTabIndex = lists.indexOf(target.list),
            onTabSelected = { vm.open(target.copy(term = target.term.ifBlank { termId }, list = lists[it]), replace = true) },
        )
    }
}

internal fun LazyListScope.sportsCourses(page: SportsCourses, target: SportsDestination.Courses, vm: CampusSportsViewModel) {
    if (page.items.isEmpty()) item { EmptyState(AppStrings.current.sportsCoursesEmpty) }
    else item { SportsSectionTitle(when (target.list) {
        SportsCourseList.MINE -> AppStrings.current.sportsCoursesSecMine
        SportsCourseList.AVAILABLE -> AppStrings.current.sportsCoursesSecAvailable
        SportsCourseList.NEXT_TERM -> AppStrings.current.sportsCoursesTabNext
        SportsCourseList.FAVORITES -> AppStrings.current.sportsFavoriteCourse
    }) }
    itemsIndexed(page.items, key = { index, row -> "${row.id}_$index" }) { _, row ->
        SportsChoice(
            row.name.ifBlank { AppStrings.current.sportsTitleCourses },
            listOf(row.teacher, row.time, row.address, row.quota).filter { it.isNotBlank() }.joinToString("\n"),
            { vm.open(SportsDestination.Course(row.id, page.termId)) }, enabled = row.id.isNotBlank() && !vm.busy,
        )
    }
}

internal fun LazyListScope.sportsCourse(page: SportsCourseDetail, vm: CampusSportsViewModel) {
    val detailFields = page.fields.ifEmpty { listOf(SportsField(AppStrings.current.sportsCoursesFieldCourse, page.course.name)) }
    val groups = detailFields.groupBy { when (it.label) {
        "上课时间", "上课地点", "课程名额" -> AppStrings.current.sportsCoursesSecSchedule // l10n-ignore
        "课程介绍" -> AppStrings.current.sportsCoursesSecIntro // l10n-ignore
        else -> AppStrings.current.sportsCoursesSecInfo
    } }
    groups.forEach { (title, fields) -> item { SportsFields(fields, title) } }
    item { SportsSectionTitle(AppStrings.current.sportsCoursesSecActions) }
    item {
        SportsCard {
            if (page.canSubmit && page.buttonName.isNotBlank()) PillButton(
                page.buttonName, { vm.confirmCourse(page, SportsCourseAction.ENROLLMENT) },
                enabled = !vm.busy && !vm.writeUncertain, modifier = Modifier.fillMaxWidth(),
                primary = true,
            )
            if (page.canFavorite) PillButton(
                if (page.favorite) AppStrings.current.sportsUnfavorite else AppStrings.current.sportsFavoriteCourse, { vm.confirmCourse(page, SportsCourseAction.FAVORITE) },
                enabled = !vm.busy && !vm.writeUncertain, modifier = Modifier.fillMaxWidth(),
            )
            ListRow(AppStrings.current.sportsTitleCourseScore, chevron = true, enabled = !vm.busy, contentPadding = PaddingValues(0.dp)) { vm.open(SportsDestination.CourseScore(page.course.id, page.termId)) }
        }
    }
}
