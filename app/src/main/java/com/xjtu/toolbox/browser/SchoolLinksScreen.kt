@file:JvmName("AndroidSchoolLinksScreenKt")

package com.xjtu.toolbox.browser

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.app.l10n.AppStrings

/** 「自动识别剪贴板」卡片的主说明：效果 + 不阻塞启动。 */
internal val CLIPBOARD_LINK_EFFECT: String
    get() = AppStrings.current.schoolLinksClipboardDescOn

/** 开关打开时的状态说明。 */
internal val CLIPBOARD_LINK_EFFECT_ON: String
    get() = AppStrings.current.schoolLinksClipboardNoteOn

/** 开关关闭时的状态说明（默认关）。 */
internal val CLIPBOARD_LINK_EFFECT_OFF: String
    get() = AppStrings.current.schoolLinksClipboardNoteOff

/**
 * Android 壳薄封装：把 `DomainVerificationManager`、系统设置 Intent 回退链与 [ClipboardSchoolLink]
 * 接到共享的 `:feature:campus` [SchoolLinksScreen]。
 */
@Composable
fun SchoolLinksScreen(
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    stateReader: (Context) -> SchoolLinksSummary = ::readSchoolLinksSummary,
    settingsOpener: (Context) -> Boolean = { openAppLinksSettings(it) },
    clipboardEnabled: Boolean = ClipboardSchoolLink.enabled,
    onClipboardEnabledChange: ((Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val changeClipboard: (Boolean) -> Unit = onClipboardEnabledChange ?: { value ->
        ClipboardSchoolLink.setEnabled(context, value)
    }
    val readSummary: () -> SchoolLinksSummary = remember(context, stateReader) {
        { stateReader(context) }
    }
    val openSettings: () -> Unit = remember(context, settingsOpener) {
        { settingsOpener(context) }
    }
    SchoolLinksScreen(
        onBack = onBack,
        onOpen = onOpen,
        readSummary = readSummary,
        onOpenSettings = openSettings,
        clipboardEnabled = clipboardEnabled,
        onClipboardEnabledChange = changeClipboard,
    )
}
