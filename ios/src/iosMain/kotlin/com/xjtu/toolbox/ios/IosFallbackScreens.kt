package com.xjtu.toolbox.ios

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.controls.PillButton
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 没接入的功能一律落到这里：说清楚是「iOS 暂不支持」，而不是出错。 */
@Composable
internal fun IosUnsupportedScreen(route: AppRoute, onBack: () -> Unit) {
    val colors = DzhzTheme.colors
    Box(
        modifier = Modifier.fillMaxSize().background(colors.page).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 360.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                IosStrings.current.fallbackIosUnsupported(BottomBarTabs.label(route)),
                color = colors.ink,
                style = DzhzTheme.type.title,
                textAlign = TextAlign.Center,
            )
            Text(
                IosStrings.current.fallbackUseOtherPlatform,
                color = colors.muted,
                style = DzhzTheme.type.small,
                textAlign = TextAlign.Center,
            )
            PillButton(IosStrings.current.commonBack, onClick = onBack, primary = true)
        }
    }
}
