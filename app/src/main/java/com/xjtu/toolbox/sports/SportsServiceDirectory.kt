package com.xjtu.toolbox.sports

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.automirrored.outlined.Rule
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.PillButton
import com.xjtu.toolbox.app.l10n.AppStrings

internal data class SportsService(
    val title: String,
    val summary: String,
    val icon: ImageVector,
    val onOpen: () -> Unit,
)

internal data class SportsServiceGroup(val title: String, val color: Color, val services: List<SportsService>)

private val courseColor = Color(0xFF346CC5)
private val runColor = Color(0xFF288577)
private val fitnessColor = Color(0xFF7860B4)

/** 首页只留查成绩、看规则、开始跑步三类高频入口；module 是学校菜单里的名字，用于读取停用说明。 */
internal fun sportsHomeGroups(vm: CampusSportsViewModel): List<SportsServiceGroup> {
    fun fitness(title: String, summary: String, icon: ImageVector, target: SportsDestination, module: String = title) =
        SportsService(title, summary, icon) { vm.enterFitnessService(module, target) }
    return listOf(
        SportsServiceGroup(AppStrings.current.sportsDirRun, runColor, listOf(
            SportsService(AppStrings.current.sportsDirRunScores, AppStrings.current.sportsDirRunScoresSub, Icons.Outlined.Insights) { vm.enter(SportsDestination.Run()) },
            SportsService(AppStrings.current.sportsDirRunRules, AppStrings.current.sportsDirRunRulesSub, Icons.AutoMirrored.Outlined.Rule) { vm.enter(SportsDestination.RunRules) },
        )),
        SportsServiceGroup(AppStrings.current.sportsDirFitness, fitnessColor, listOf(
            fitness(AppStrings.current.sportsTitleFitness, AppStrings.current.sportsDirFitnessScoresSub, Icons.Outlined.Assessment, SportsDestination.Fitness, module = "一年多测成绩"), // l10n-ignore
            fitness(AppStrings.current.sportsTitleGraduation, AppStrings.current.sportsDirFitnessGradSub, Icons.Outlined.School, SportsDestination.Graduation),
            SportsService(AppStrings.current.sportsDirStandards, AppStrings.current.sportsDirStandardsSub, Icons.Outlined.Equalizer) { vm.enter(SportsDestination.Standards) },
            fitness(AppStrings.current.sportsTitleNotices, AppStrings.current.sportsDirNoticesSub, Icons.Outlined.Campaign, SportsDestination.Notices()),
            fitness(AppStrings.current.sportsTitleQrcode, AppStrings.current.sportsDirQrSub, Icons.Outlined.QrCode2, SportsDestination.QrCode),
        )),
        SportsServiceGroup(AppStrings.current.sportsTitleCourses, courseColor, listOf(
            SportsService(AppStrings.current.sportsDirCourseQuery, AppStrings.current.sportsDirCourseQuerySub, Icons.Outlined.SportsBasketball) { vm.enter(SportsDestination.Courses()) },
        )),
    )
}

internal fun LazyListScope.sportsServiceDirectory(groups: List<SportsServiceGroup>, enabled: Boolean) {
    groups.forEach { group -> item(key = group.title) { SportsDirectorySection(group, enabled) } }
}

@Composable
internal fun SportsStartRunButton(onStartRun: () -> Unit, busy: () -> Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            AppStrings.current.sportsDirLiveRunNote,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
        // 学校菜单读取期间不响应（读完的导航会换掉实时乐跑页的内容键，网页重载），但不置灰：读取很短，置灰只会闪一下
        PillButton(onClick = { if (!busy()) onStartRun() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            primary = true) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Outlined.DirectionsRun, null, Modifier.size(20.dp), tint = DzhzTheme.colors.onAccent)
                Text(AppStrings.current.sportsDirStartLiveRun, color = DzhzTheme.colors.onAccent)
            }
        }
    }
}

/** 一组一张卡：组名在卡外，入口在卡内按行排列。 */
@Composable
private fun SportsDirectorySection(group: SportsServiceGroup, enabled: Boolean) {
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SportsSectionTitle(group.title)
        SolidCard(Modifier.fillMaxWidth()) {
            group.services.forEach { service ->
                ListRow(
                    service.title,
                    note = service.summary,
                    leading = { IconTile(service.icon, group.color, size = 40.dp) },
                    chevron = true, titleLines = Int.MAX_VALUE, noteLines = Int.MAX_VALUE,
                    onClickLabel = AppStrings.current.sportsDirOpenService(service.title),
                    // 读取学校菜单时点不动，但不变淡：读取很短，变淡只会闪一下
                    onClick = service.onOpen.takeIf { enabled },
                )
            }
        }
    }
}
