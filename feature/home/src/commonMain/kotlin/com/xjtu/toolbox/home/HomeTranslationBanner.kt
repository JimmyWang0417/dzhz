package com.xjtu.toolbox.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.L10nTbdMarkers
import com.xjtu.toolbox.l10n.L10nTbdSource
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.l10n.TranslationStatus
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.controls.Glyphs
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.TextSizes

/** 横幅展示条件：只对非简体中文界面展示，且当前版本 + 语言下没被关掉。 */
internal fun shouldShowTranslationBanner(language: ResolvedLanguage, dismissed: Boolean): Boolean =
    language != ResolvedLanguage.ZH_CN && !dismissed

/** 横幅在 [language] 下的文案档位：有待定译文时多一句 `(?)` 说明。 */
internal fun translationBannerHasTbd(language: ResolvedLanguage, sources: Iterable<L10nTbdSource>): Boolean =
    TranslationStatus.hasTbd(language, sources)

/**
 * 首页「翻译协作」横幅：界面不是简体中文时，邀请用户参与翻译校对。
 * 点整张卡跳转到 [TranslationStatus.CONTRIBUTION_URL]；右上角关闭后，在同一版本 + 同一语言下不再出现。
 */
@Composable
internal fun HomeTranslationBanner(
    host: HomeHost,
    modifier: Modifier = Modifier,
) {
    val language = AppLocale.current
    val version = host.appVersion
    var dismissedNow by remember(version, language) { mutableStateOf(false) }
    val storedDismissed = remember(version, language) {
        runCatching { SettingsStore().isTranslationBannerDismissed(version, language) }.getOrDefault(false)
    }
    if (!shouldShowTranslationBanner(language, dismissedNow || storedDismissed)) return

    val sources = remember(host.translationSources) { listOf<L10nTbdSource>(CommonStrings, HomeStrings) + host.translationSources }
    val hasTbd = translationBannerHasTbd(language, sources)
    val strings = HomeStrings.current
    val uriHandler = LocalUriHandler.current
    val scheme = DzhzTheme.colors

    SolidCard(
        modifier.fillMaxWidth(),
        onClick = { runCatching { uriHandler.openUri(TranslationStatus.CONTRIBUTION_URL) } },
        padding = PaddingValues(start = 18.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Text(strings.translationBannerTitle, color = scheme.accent, fontSize = TextSizes.Body, fontWeight = FontWeight.SemiBold)
                Text(strings.translationBannerPrompt, color = scheme.muted, fontSize = TextSizes.Small)
                if (hasTbd) {
                    val sample = "${L10nTbdMarkers.START}${strings.translationBannerTbdSample}${L10nTbdMarkers.END}"
                    Text(strings.translationBannerTbdNote(sample), color = scheme.muted, fontSize = TextSizes.Small)
                }
            }
            AppIconButton(onClick = {
                dismissedNow = true
                runCatching { SettingsStore().dismissTranslationBanner(version, language) }
            }) {
                Icon(Glyphs.Close, contentDescription = strings.translationBannerClose, modifier = Modifier.size(18.dp))
            }
        }
    }
}
