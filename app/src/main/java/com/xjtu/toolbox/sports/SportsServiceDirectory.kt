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
        SportsServiceGroup("乐跑", runColor, listOf(
            SportsService("成绩与记录", "学期成绩、A/B 类计次与每日记录", Icons.Outlined.Insights) { vm.enter(SportsDestination.Run()) },
            SportsService("规则与进度", "学校跑步要求与本学期进度", Icons.AutoMirrored.Outlined.Rule) { vm.enter(SportsDestination.RunRules) },
        )),
        SportsServiceGroup("体质测试", fitnessColor, listOf(
            fitness("体测成绩", "各学年成绩与分项历史", Icons.Outlined.Assessment, SportsDestination.Fitness, module = "一年多测成绩"),
            fitness("毕业分数", "学校核定的毕业体测成绩", Icons.Outlined.School, SportsDestination.Graduation),
            SportsService("评分标准", "单项评分与附加分试算", Icons.Outlined.Equalizer) { vm.enter(SportsDestination.Standards) },
            fitness("体测公告", "学校发布的体测通知", Icons.Outlined.Campaign, SportsDestination.Notices()),
            fitness("体测二维码", "测试现场出示", Icons.Outlined.QrCode2, SportsDestination.QrCode),
        )),
        SportsServiceGroup("体育课程", courseColor, listOf(
            SportsService("课程查询", "我的课程、选课与课程成绩", Icons.Outlined.SportsBasketball) { vm.enter(SportsDestination.Courses()) },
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
            "开跑后，看到「后台定位已开启」再锁屏或切换应用。需要精确定位和通知权限，可从通知中停止后台定位。",
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
        // 学校菜单读取期间不响应（读完的导航会换掉实时乐跑页的内容键，网页重载），但不置灰：读取很短，置灰只会闪一下
        PillButton(onClick = { if (!busy()) onStartRun() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            primary = true) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Outlined.DirectionsRun, null, Modifier.size(20.dp), tint = DzhzTheme.colors.onAccent)
                Text("开始实时乐跑", color = DzhzTheme.colors.onAccent)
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
                    onClickLabel = "打开${service.title}",
                    // 读取学校菜单时点不动，但不变淡：读取很短，变淡只会闪一下
                    onClick = service.onOpen.takeIf { enabled },
                )
            }
        }
    }
}
