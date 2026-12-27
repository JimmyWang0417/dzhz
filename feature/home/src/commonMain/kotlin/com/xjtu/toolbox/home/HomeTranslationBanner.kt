package com.xjtu.toolbox.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Language
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.L10nTbdSource
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.l10n.TranslationStatus
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.l10n.CommonStrings
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
    val accent = MiuixTheme.colorScheme.primary
    val ink = MiuixTheme.colorScheme.onSurface
    val painter = rememberVectorPainter(Icons.Rounded.Language)
    val shape = RoundedCornerShape(EDITORIAL_RADIUS)

    Box(
        modifier
            .fillMaxWidth()
            .editorialPaper()
            .clip(shape)
            .background(accent.copy(alpha = 0.12f))
            .drawBehind { drawTiltedWatermark(painter, accent) }
            .clickable { runCatching { uriHandler.openUri(TranslationStatus.CONTRIBUTION_URL) } },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(strings.translationBannerTitle, color = accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    strings.translationBannerPrompt,
                    color = ink.copy(alpha = 0.8f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (hasTbd) {
                    Text(
                        strings.translationBannerTbdNote,
                        color = ink.copy(alpha = 0.8f),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            IconButton(onClick = {
                dismissedNow = true
                runCatching { SettingsStore().dismissTranslationBanner(version, language) }
            }) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = strings.translationBannerClose,
                    tint = ink.copy(alpha = 0.55f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** 右下角探出边缘、略微倾斜的低透明度水印，和分类卡的水印同一套位置与尺寸比例。 */
private fun DrawScope.drawTiltedWatermark(
    painter: Painter,
    color: Color,
) {
    val wm = homeCardWatermarkSizeDp(size.width / density, size.height / density).dp.toPx() * 1.4f
    translate(left = size.width - wm * 0.86f, top = size.height - wm * 0.86f) {
        rotate(degrees = -14f, pivot = Offset(wm / 2f, wm / 2f)) {
            with(painter) {
                draw(size = Size(wm, wm), alpha = 0.14f, colorFilter = ColorFilter.tint(color))
            }
        }
    }
}
