package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.settings.BuildNotices
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.NoticeTone

val LocalBuildNotices = staticCompositionLocalOf { BuildNotices() }

/** PR 测试包、开发版的风险提醒；正式包是 null，不显示。 */
@Composable
fun BuildNotice(text: String?, modifier: Modifier = Modifier) {
    if (text != null) NoticeBar(text, modifier, tone = NoticeTone.Warning)
}
