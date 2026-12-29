package com.xjtu.toolbox.legal

import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.settings.l10n.SettingsStrings

/**
 * 用户协议与隐私政策的**唯一正文**。
 *
 * 以前这份内容有两份：首次启动那一页是完整的八条，设置里的「用户协议与隐私政策」
 * 是另外手写的两段摘要。两边措辞、范围都不一样——用户在设置里读到的并不是他当初
 * 同意的那份，改一处漏一处。现在两个入口都渲染这里。
 *
 * 改条款时记得同步递增 `CredentialStore.CURRENT_EULA_VERSION`，否则老用户不会被要求重新同意。
 */
object Eula {

    data class Section(val title: String, val body: AnnotatedString)

    @Composable
    fun sections(): List<Section> {
        val strings = SettingsStrings.current
        val boldStyle = SpanStyle(
            fontWeight = FontWeight.Bold,
            color = DzhzTheme.colors.accent,
        )
        return listOf(
            Section(
                strings.eulaS1Title,
                buildAnnotatedString {
                    append(strings.eulaS1P1)
                    pushStyle(boldStyle); append(strings.eulaS1Bold); pop()
                    append(strings.eulaS1P2)
                }
            ),
            Section(
                strings.eulaS2Title,
                buildAnnotatedString {
                    append(strings.eulaS2P1)
                    pushStyle(boldStyle); append(strings.eulaS2Bold); pop()
                }
            ),
            Section(
                strings.eulaS3Title,
                buildAnnotatedString {
                    append(strings.eulaS3P1)
                    pushStyle(boldStyle); append(strings.eulaS3Bold); pop()
                    append(strings.eulaS3P2)
                }
            ),
            Section(
                strings.eulaS4Title,
                buildAnnotatedString {
                    append(strings.eulaS4P1)
                }
            ),
            Section(
                strings.eulaS5Title,
                buildAnnotatedString {
                    append(strings.eulaS5P1)
                }
            ),
            Section(
                strings.eulaS6Title,
                buildAnnotatedString {
                    append(strings.eulaS6P1)
                    pushStyle(boldStyle); append(strings.eulaS6Bold1); pop()
                    append(strings.eulaS6P2)
                    pushStyle(boldStyle); append(strings.eulaS6Bold2); pop()
                    append(strings.eulaS6P3)
                }
            ),
            Section(
                strings.eulaS7Title,
                buildAnnotatedString {
                    append(strings.eulaS7P1)
                }
            ),
            Section(
                strings.eulaS8Title,
                buildAnnotatedString {
                    append(strings.eulaS8P1)
                }
            )
        )
    }

    /** 条款正文卡片。首启页和设置页共用，保证两处一字不差。 */
    @Composable
    fun Body(modifier: Modifier = Modifier) {
        val items = sections()
        SolidCard(modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                items.forEachIndexed { idx, section ->
                    if (idx > 0) Spacer(Modifier.height(12.dp))
                    Text(
                        section.title,
                        style = DzhzTheme.type.small.strong,
                        fontWeight = FontWeight.Bold,
                        color = DzhzTheme.colors.accent,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        section.body,
                        style = DzhzTheme.type.small,
                        color = DzhzTheme.colors.ink,
                        lineHeight = 20.sp,
                    )
                }
            }
        }
    }
}
