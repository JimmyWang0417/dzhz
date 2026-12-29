package com.xjtu.toolbox.legal

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.glass.tabContentBottomPadding
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.glassSource
import io.github.dzhz.ui.glass.glassTop
import io.github.dzhz.ui.glass.withoutTop
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.ui.components.BuildNotice
import com.xjtu.toolbox.ui.components.LocalBuildNotices

// ══════════════════════════════════════════
//  用户协议弹窗
// ══════════════════════════════════════════

@Composable
fun EulaScreen(onAccept: () -> Unit) {
    val strings = SettingsStrings.current
    val scrollState = rememberScrollState()
    var canAccept by remember { mutableStateOf(false) }
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    io.github.dzhz.ui.glass.ReportScrollPosition(scrollState, scrollBehavior)

    // 滚动到底部才可同意。
    //
    // 平板上协议一屏放得下，`maxValue` 永远是 0 —— 旧的「maxValue > 0」判断于是
    // 永远不解锁，同意按钮一直是灰的，新装用户直接卡在首启。
    // 内容一屏放得下时根本没有「滑到底」这回事，视为已读完即可。
    //
    // `viewportSize > 0` 是「已经量过一次」的信号：首帧布局前 canScrollForward
    // 也是 false，不先等布局的话手机上会一进来就解锁。
    val reachedEnd by remember {
        derivedStateOf {
            scrollState.viewportSize > 0 &&
                (!scrollState.canScrollForward || scrollState.value >= scrollState.maxValue - 50)
        }
    }
    LaunchedEffect(reachedEnd) { if (reachedEnd) canAccept = true }


    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    PageScaffold(
        title = strings.eulaScreenTitle,
        scrollBehavior = scrollBehavior,
    ) { page ->
        // 宽屏上一行正文横跨整个平板宽度没法读，限宽居中；手机窄于 720dp，布局不变。
        // 滚动挂在整个内容区上，限宽放在滚动里面：两侧留白也能滑，双手握平板从边上起滑也读得到底（#1040）
        Box(
            Modifier
                .fillMaxSize()
                
                ,
            contentAlignment = Alignment.TopCenter,
        ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState).tabContentBottomPadding()
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp + page.top))
            BuildNotice(LocalBuildNotices.current.eula, Modifier.padding(bottom = 16.dp))
            Text(
                strings.eulaIntro,
                style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted
            )
            Spacer(Modifier.height(16.dp))

            com.xjtu.toolbox.legal.Eula.Body()

            Spacer(Modifier.height(16.dp))

            if (!canAccept) {
                Text(
                    strings.eulaScrollHint,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
            }

            PillButton(
                text = strings.eulaAcceptButton,
                onClick = onAccept,
                enabled = canAccept,
                primary = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(32.dp))
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
        }
    }
}
