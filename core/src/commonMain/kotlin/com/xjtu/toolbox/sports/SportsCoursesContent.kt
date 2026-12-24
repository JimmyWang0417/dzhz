package com.xjtu.toolbox.sports

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.ui.components.EmptyState
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import com.xjtu.toolbox.ui.components.appTonalTextButtonColors

internal fun LazyListScope.sportsCourseFilters(termId: String, target: SportsDestination.Courses, vm: CampusSportsViewModel) {
    val lists = SportsCourseList.entries
    item("course-tabs") {
        SportsFilters(
            tabs = listOf("我的课程", "本学期课程", "下学期预选", "收藏"),
            selectedTabIndex = lists.indexOf(target.list),
            onTabSelected = { vm.open(target.copy(term = target.term.ifBlank { termId }, list = lists[it]), replace = true) },
        )
    }
}

internal fun LazyListScope.sportsCourses(page: SportsCourses, target: SportsDestination.Courses, vm: CampusSportsViewModel) {
    if (page.items.isEmpty()) item { EmptyState("暂无课程") }
    else item { SportsSectionTitle(when (target.list) {
        SportsCourseList.MINE -> "已选课程"
        SportsCourseList.AVAILABLE -> "本学期可选课程"
        SportsCourseList.NEXT_TERM -> "下学期预选"
        SportsCourseList.FAVORITES -> "收藏课程"
    }) }
    itemsIndexed(page.items, key = { index, row -> "${row.id}_$index" }) { _, row ->
        SportsChoice(
            row.name.ifBlank { "体育课程" },
            listOf(row.teacher, row.time, row.address, row.quota).filter { it.isNotBlank() }.joinToString("\n"),
            { vm.open(SportsDestination.Course(row.id, page.termId)) }, enabled = row.id.isNotBlank() && !vm.busy,
            icon = Icons.AutoMirrored.Outlined.MenuBook,
        )
    }
}

internal fun LazyListScope.sportsCourse(page: SportsCourseDetail, vm: CampusSportsViewModel) {
    val detailFields = page.fields.ifEmpty { listOf(SportsField("课程", page.course.name)) }
    val groups = detailFields.groupBy { when (it.label) {
        "上课时间", "上课地点", "课程名额" -> "上课安排"
        "课程介绍" -> "课程介绍"
        else -> "课程信息"
    } }
    groups.forEach { (title, fields) -> item { SportsFields(fields, title) } }
    item { SportsSectionTitle("课程办理") }
    item {
        SportsCard {
            if (page.canSubmit && page.buttonName.isNotBlank()) TextButton(
                page.buttonName, { vm.confirmCourse(page, SportsCourseAction.ENROLLMENT) },
                enabled = !vm.busy && !vm.writeUncertain, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
            if (page.canFavorite) TextButton(
                if (page.favorite) "取消收藏" else "收藏课程", { vm.confirmCourse(page, SportsCourseAction.FAVORITE) },
                enabled = !vm.busy && !vm.writeUncertain, modifier = Modifier.fillMaxWidth(),
                colors = appTonalTextButtonColors(),
            )
            TextButton("课程成绩", { vm.open(SportsDestination.CourseScore(page.course.id, page.termId)) }, enabled = !vm.busy,
                modifier = Modifier.fillMaxWidth(), colors = appTonalTextButtonColors())
        }
    }
}
