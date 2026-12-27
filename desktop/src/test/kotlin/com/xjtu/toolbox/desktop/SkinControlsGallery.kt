package com.xjtu.toolbox.desktop

import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.controls.AppCheckbox
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.controls.AppSlider
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.ClosedState
import androidx.compose.foundation.layout.height
import io.github.dzhz.ui.skin.propSize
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
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.AppChipTabRow
import io.github.dzhz.ui.controls.AppFilterChip
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SettingsIcon
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.skin.drawSkinScene

/**
 * 控件陈列页：各页共用的真控件摆在一起，看一套主题换得齐不齐；升级 MIUIX、COUI 以后也看它有没有变样。
 * 要新增共用控件，把它的几种样子一起摆进来。出图：`./gradlew :desktop:renderHomePreview -PhomePreview=skin-controls-default.png`。
 */
@Composable
internal fun SkinControlsGallery() {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val colors = DzhzTheme.colors
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SearchField("", {}, label = "搜索课程", modifier = Modifier.fillMaxWidth())
        Box(Modifier.padding(top = 6.dp).focusRequester(focus)) { SearchField("高等", {}, label = "搜索课程", modifier = Modifier.fillMaxWidth()) }
        AppSegmentedTabs(listOf("日", "周", "月"), 1, {}, Modifier.fillMaxWidth())
        AppChipTabRow(listOf("全部", "2026 春", "2025 秋", "通核"), "全部", {}, { it }, bleed = 16.dp)
        SolidCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                for ((name, score) in listOf("高等数学II" to 92, "大学物理" to 86, "大学化学" to 58)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(name, style = DzhzTheme.type.body)
                            Text("4.0 学分 · 考试", style = DzhzTheme.type.note, color = colors.muted)
                        }
                        Text(
                            "$score", style = DzhzTheme.type.title,
                            color = if (score < 60) colors.danger else if (score >= 90) colors.accent else colors.accent,
                        )
                    }
                }
            }
        }
        SettingsCard {
            SwitchPreference("上课勿扰", true, {}, summary = "上课时静音", startAction = { SettingsIcon(Icons.Default.DarkMode, colors.accent) })
            SwitchPreference("消息角标", false, {}, startAction = { SettingsIcon(Icons.Default.Notifications, colors.accent) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("预约", {}, Modifier.weight(1f), primary = true)
            PillButton("取消", {}, Modifier.weight(1f), primary = true, tonal = true)
            PillButton("约满", {}, Modifier.weight(1f), enabled = false, primary = true)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextLink("查看全部", {}, chevron = true)
            TextLink("重试", {})
            TextLink("已发送", {}, enabled = false)
        }
        TextField("二手教材出一本", {}, Modifier.fillMaxWidth(), label = "标题")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            AppCheckbox(true, {})
            AppCheckbox(false, {})
            AppFilterChip(true, {}, "未读")
            AppFilterChip(false, {}, "作业")
        }
        ProgressLine(progress = 0.6f)
        AppSlider(0.6f, {})
        Row {
            LoadingState(modifier = Modifier.weight(1f), compact = true)
            EmptyState("这里还没有内容", "过会儿再来", modifier = Modifier.weight(1f), compact = true)
        }
        Row {
            ErrorState("无法连接到服务器，请检查网络", {}, Modifier.weight(1f), compact = true)
            ClosedState("还没到预约时间", "每天 8:40 开放", Modifier.weight(1f), compact = true, onRefresh = {})
        }
        val banner = remember { io.github.dzhz.ui.overlay.BannerState() }
        LaunchedEffect(Unit) { banner.show("已加到首页") }
        Box(Modifier.fillMaxWidth().height(56.dp)) { io.github.dzhz.ui.overlay.BannerHost(banner) }
    }
}

/** 主题画的全部卡片画面，1×1 一排排摆开；最下面拿同一幅画试各种尺寸，灰框是字能用的地方。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun SkinScenesGallery() {
    val skin = com.xjtu.toolbox.ui.skin.AppSkins.current?.look ?: return
    val tone = io.github.dzhz.ui.skin.LocalSkinTone.current ?: return
    val titles = com.xjtu.toolbox.home.AppServices.all.associate { it.route.id.substringBefore('?') to it.title }
    @Composable
    fun Cell(key: String, w: Int, h: Int, crowded: Boolean = false, alert: Boolean = false, frame: Boolean = false) {
        val scene = skin.scenes.getValue(key)
        Box(
            Modifier.size((w * 84 + (w - 1) * 8).dp, (h * 84 + (h - 1) * 8).dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)).drawBehind {
                val l = io.github.dzhz.ui.skin.sceneLayout(size.width, size.height, density, crowded, scene.bleed, prop = scene.propSize)
                drawSkinScene(scene, tone, l, alert, solid = true)
                if (frame) drawRect(
                    androidx.compose.ui.graphics.Color(0x33000000), size = androidx.compose.ui.geometry.Size(size.width - l.endReserve, size.height - l.bottomReserve),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                )
            },
        ) { Text(titles[key] ?: "网站导航", Modifier.padding(9.dp), style = DzhzTheme.type.note) }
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
    val skin = com.xjtu.toolbox.ui.skin.AppSkins.current?.look ?: return
    val tone = io.github.dzhz.ui.skin.LocalSkinTone.current ?: return
    val titles = com.xjtu.toolbox.home.AppServices.all.associate { it.route.id.substringBefore('?') to it }
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        skin.scenes.keys.chunked(17)[part].forEach { key ->
            val scene = skin.scenes.getValue(key)
            val title = titles[key]?.title ?: "网站导航"
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in listOf(listOf(2 to 2), listOf(1 to 1, 2 to 1))) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((w, h) in row) Box(
                        Modifier.size((w * 84 + (w - 1) * 8).dp, (h * 84 + (h - 1) * 8).dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)).drawBehind {
                            drawSkinScene(scene, tone, io.github.dzhz.ui.skin.sceneLayout(size.width, size.height, density, false, scene.bleed, prop = scene.propSize), false, solid = true)
                        },
                    ) {
                        Column(Modifier.padding(if (w * h == 1) 9.dp else 13.dp)) {
                            Text(title, style = DzhzTheme.type.note, color = tone.summaryOnScene)
                            if (h > 1) Text(titles[key]?.subtitle ?: "常用网站", style = DzhzTheme.type.note, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
}
