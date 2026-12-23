package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.ui.skin.propSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.AppChipTabRow
import com.xjtu.toolbox.ui.components.AppFilterChip
import com.xjtu.toolbox.ui.components.AppSearchBar
import com.xjtu.toolbox.ui.components.AppSegmentedTabs
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.CouiSettingsIcon
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.LinearProgressIndicator
import com.xjtu.toolbox.ui.components.LoadingState
import com.xjtu.toolbox.ui.components.SwitchPreference
import com.xjtu.toolbox.ui.components.appTonalButtonColors
import com.xjtu.toolbox.ui.skin.drawSkinScene
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 各页共用的真控件摆在一起，看一套主题换得齐不齐。 */
@Composable
internal fun SkinControlsGallery() {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val colors = MiuixTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        AppSearchBar("", {}, label = "搜索课程", modifier = Modifier.fillMaxWidth())
        Box(Modifier.padding(top = 6.dp).focusRequester(focus)) { AppSearchBar("高等", {}, label = "搜索课程", modifier = Modifier.fillMaxWidth()) }
        AppSegmentedTabs(listOf("日", "周", "月"), 1, {}, Modifier.fillMaxWidth())
        AppChipTabRow(listOf("全部", "2026 春", "2025 秋", "通核"), "全部", {}, { it }, bleed = 16.dp)
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors(color = AppCardColor)) {
            Column(Modifier.padding(16.dp)) {
                for ((name, score) in listOf("高等数学II" to 92, "大学物理" to 86, "大学化学" to 58)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MiuixTheme.textStyles.body1)
                            Text("4.0 学分 · 考试", style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary)
                        }
                        Text(
                            "$score", style = MiuixTheme.textStyles.title3,
                            color = if (score < 60) colors.error else if (score >= 90) colors.primary else colors.primaryVariant,
                        )
                    }
                }
            }
        }
        CouiSettingsCard {
            SwitchPreference("上课勿扰", true, {}, summary = "上课时静音", startAction = { CouiSettingsIcon(Icons.Default.DarkMode, colors.primary) })
            SwitchPreference("消息角标", false, {}, startAction = { CouiSettingsIcon(Icons.Default.Notifications, colors.primary) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({}, Modifier.weight(1f), colors = ButtonDefaults.buttonColorsPrimary()) { Text("预约", color = colors.onPrimary) }
            Button({}, Modifier.weight(1f), colors = appTonalButtonColors()) { Text("取消") }
        }
        TextField("二手教材出一本", {}, Modifier.fillMaxWidth(), label = "标题")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(ToggleableState.On, {})
            Checkbox(ToggleableState.Off, {})
            AppFilterChip(true, {}, "未读")
            AppFilterChip(false, {}, "作业")
        }
        LinearProgressIndicator(progress = 0.6f)
        Slider(0.6f, {})
        Row {
            LoadingState(modifier = Modifier.weight(1f))
            EmptyState("这里还没有内容", modifier = Modifier.weight(1f))
        }
    }
}

/** 主题画的全部卡片画面，1×1 一排排摆开；最下面拿同一幅画试各种尺寸，灰框是字能用的地方。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun SkinScenesGallery() {
    val skin = com.xjtu.toolbox.ui.skin.AppSkins.current ?: return
    val tone = com.xjtu.toolbox.ui.skin.LocalSkinTone.current ?: return
    val titles = com.xjtu.toolbox.home.AppServices.all.associate { it.route.id.substringBefore('?') to it.title }
    @Composable
    fun Cell(key: String, w: Int, h: Int, crowded: Boolean = false, alert: Boolean = false, frame: Boolean = false) {
        val scene = skin.scenes.getValue(key)
        Box(
            Modifier.size((w * 84 + (w - 1) * 8).dp, (h * 84 + (h - 1) * 8).dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)).drawBehind {
                val l = com.xjtu.toolbox.ui.skin.sceneLayout(size.width, size.height, density, crowded, scene.bleed, prop = scene.propSize)
                drawSkinScene(scene, tone, l, alert, solid = true)
                if (frame) drawRect(
                    androidx.compose.ui.graphics.Color(0x33000000), size = androidx.compose.ui.geometry.Size(size.width - l.endReserve, size.height - l.bottomReserve),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                )
            },
        ) { Text(titles[key] ?: "网站导航", Modifier.padding(9.dp), style = MiuixTheme.textStyles.footnote1) }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            skin.scenes.keys.forEach { Cell(it, 1, 1) }
            Cell("campus_card", 1, 1, alert = true)
        }
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Cell("campus_card", 2, 2, frame = true)
            Cell("campus_card", 2, 2, crowded = true, frame = true)
            Cell("campus_bus", 3, 1, frame = true)
            Cell("campus_bus", 3, 2, frame = true)
            Cell("campus_bus", 3, 2, crowded = true, frame = true)
            Cell("library", 1, 2, frame = true)
            Cell("library", 2, 1, frame = true)
            Cell("library", 2, 3, frame = true)
            Cell("library", 2, 3, crowded = true, frame = true)
        }
    }
}

/** 每张功能卡摆 1×1、2×1、2×2，看画面撑不撑得住。[part] 分两页。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun SkinSamplesGallery(part: Int) {
    val skin = com.xjtu.toolbox.ui.skin.AppSkins.current ?: return
    val tone = com.xjtu.toolbox.ui.skin.LocalSkinTone.current ?: return
    val titles = com.xjtu.toolbox.home.AppServices.all.associate { it.route.id.substringBefore('?') to it }
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        skin.scenes.keys.chunked(17)[part].forEach { key ->
            val scene = skin.scenes.getValue(key)
            val title = titles[key]?.title ?: "网站导航"
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in listOf(listOf(2 to 2), listOf(1 to 1, 2 to 1))) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((w, h) in row) Box(
                        Modifier.size((w * 84 + (w - 1) * 8).dp, (h * 84 + (h - 1) * 8).dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)).drawBehind {
                            drawSkinScene(scene, tone, com.xjtu.toolbox.ui.skin.sceneLayout(size.width, size.height, density, false, scene.bleed, prop = scene.propSize), false, solid = true)
                        },
                    ) {
                        Column(Modifier.padding(if (w * h == 1) 9.dp else 13.dp)) {
                            Text(title, style = MiuixTheme.textStyles.footnote1, color = tone.summaryOnScene)
                            if (h > 1) Text(titles[key]?.subtitle ?: "常用网站", style = MiuixTheme.textStyles.footnote1, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
}
