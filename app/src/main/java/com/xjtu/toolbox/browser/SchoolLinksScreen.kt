package com.xjtu.toolbox.browser

import androidx.compose.ui.semantics.semantics
import io.github.dzhz.ui.lists.SwitchPreference
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.adaptive.readableWidth
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.theme.SemanticColors
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.feedback.overScrollVertical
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
 * 「校园链接」（#1056）独立功能页：不是设置页里的一行。
 *
 * 从上到下：
 * 1. 顶部「粘贴链接，直接打开」——一个输入框，粘贴 / 输入校园链接直接交给内置浏览器（辅助入口）；
 * 2. 「默认打开校园链接」——系统「打开支持的链接」的授权状态、效果说明、去系统设置；开启步骤与厂商差异折叠在卡内；
 * 3. 「自动识别剪贴板」——回到盒子时看一眼剪贴板，有校园链接就让小岱冒泡，点气泡直接进内置浏览器。
 * 不做首启强引导——用户自己打开这一页才会看到这些。
 *
 * @param onOpen 把校验通过的校园网址交给导航层（会以 `Browser(url, external = true)` 打开）
 * @param stateReader 读系统授权状态；默认问 `DomainVerificationManager`，单测可注入
 * @param settingsOpener 跳系统设置；默认走 [openAppLinksSettings] 的回退链，单测可注入
 * @param clipboardEnabled 剪贴板识别开关当前值；默认读 [ClipboardSchoolLink.enabled]（默认关）
 * @param onClipboardEnabledChange 拨动开关；默认写进 [ClipboardSchoolLink]，单测可注入
 */
@Composable
fun SchoolLinksScreen(
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    stateReader: (android.content.Context) -> SchoolLinksSummary = ::readSchoolLinksSummary,
    settingsOpener: (android.content.Context) -> Boolean = { openAppLinksSettings(it) },
    clipboardEnabled: Boolean = ClipboardSchoolLink.enabled,
    onClipboardEnabledChange: ((Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val changeClipboard: (Boolean) -> Unit = onClipboardEnabledChange ?: { value ->
        ClipboardSchoolLink.setEnabled(context, value)
    }
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    // 系统授权状态只能问 DomainVerificationManager：首次组合读一次，从系统设置返回（ON_RESUME）再读一次
    var summary by remember { mutableStateOf(stateReader(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        summary = stateReader(context)
    }

    fun submit() {
        when (val parsed = parseSchoolLinkInput(input)) {
            is SchoolLinkInput.Invalid -> error = parsed.message
            is SchoolLinkInput.Open -> {
                error = null
                // 从粘贴入口打开时顺带确认一次授权状态：没开启就给一句轻提示告诉用户去哪儿开，不拦着打开
                val fresh = stateReader(context)
                summary = fresh
                if (fresh.status != SchoolLinksStatus.ACTIVE) {
                    showBriefMessage(AppStrings.current.schoolLinksOpenedToast)
                }
                onOpen(parsed.url)
            }
        }
    }

    PageScaffold(
        title = AppStrings.current.schoolLinksTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        val scroll = rememberReportedScrollState(scrollBehavior)
        Column(
            Modifier
                .fillMaxSize()
                .readableWidth()
                .overScrollVertical()
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(page.top + 8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OpenLinkCard(
                    input = input,
                    onInputChange = {
                        input = it
                        error = null
                    },
                    error = error,
                    onClear = {
                        input = ""
                        error = null
                    },
                    onSubmit = { submit() },
                )
                DefaultOpenCard(
                    summary = summary,
                    onOpenSettings = { settingsOpener(context) },
                )
                ClipboardCard(
                    enabled = clipboardEnabled,
                    onEnabledChange = changeClipboard,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * 「默认打开校园链接」卡：系统授权状态 + 效果说明 + 去系统设置，以及收在同一张卡里的折叠说明。
 *
 * 用户一眼必须知道的（现在是什么状态、开启后有什么效果、去哪儿开）常显；
 * 开启步骤、厂商差异、开关打不开的排查默认折叠——需要的人自己点开，不把整页堆满字。
 */
@Composable
private fun DefaultOpenCard(
    summary: SchoolLinksSummary,
    onOpenSettings: () -> Unit,
) {
    val copy = schoolLinksCopy(summary)
    val active = summary.status == SchoolLinksStatus.ACTIVE
    val tone = if (active) SemanticColors.current.success else SemanticColors.current.warning
    var stepsOpen by remember { mutableStateOf(false) }
    var vendorsOpen by remember { mutableStateOf(false) }
    var troubleOpen by remember { mutableStateOf(false) }
    val divider = DzhzTheme.colors.outline
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Language,
                    contentDescription = null,
                    tint = DzhzTheme.colors.accent,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    AppStrings.current.schoolLinksDefaultOpen,
                    style = DzhzTheme.type.small.strong,
                    fontWeight = FontWeight.Bold,
                    color = DzhzTheme.colors.ink,
                )
            }
            Spacer(Modifier.height(6.dp))
            // 只讲默认打开这一件事；剪贴板识别在下一张卡里，两者互不依赖
            Text(
                SCHOOL_LINKS_EFFECT,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (active) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = tone.foreground,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    copy.title,
                    style = DzhzTheme.type.small.strong,
                    fontWeight = FontWeight.Bold,
                    color = DzhzTheme.colors.ink,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                copy.detail,
                style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted,
            )
            Spacer(Modifier.height(12.dp))
            PillButton(
                text = copy.actionLabel,
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth(),
            )
            CollapsedSection(title = AppStrings.current.schoolLinksHowToEnable, expanded = stepsOpen, onToggle = { stepsOpen = !stepsOpen }) {
                StepLine("1", AppStrings.current.schoolLinksStep1)
                StepLine("2", AppStrings.current.schoolLinksStep2)
                StepLine("3", AppStrings.current.schoolLinksStep3)
                StepLine("4", AppStrings.current.schoolLinksStep4)
                Text(
                    AppStrings.current.schoolLinksFallbackPath,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
            SectionDivider(0.dp, 0.dp)
            CollapsedSection(title = AppStrings.current.schoolLinksVendorsTitle, expanded = vendorsOpen, onToggle = { vendorsOpen = !vendorsOpen }) {
                VendorRow(AppStrings.current.schoolLinksVendorSamsung, AppStrings.current.schoolLinksVendorSamsungDesc)
                VendorRow(AppStrings.current.schoolLinksVendorXiaomi, AppStrings.current.schoolLinksVendorXiaomiDesc)
                VendorRow(AppStrings.current.schoolLinksVendorHuawei, AppStrings.current.schoolLinksVendorHuaweiDesc)
                VendorRow(AppStrings.current.schoolLinksVendorOppo, AppStrings.current.schoolLinksVendorOppoDesc)
                VendorRow(AppStrings.current.schoolLinksVendorVivo, AppStrings.current.schoolLinksVendorVivoDesc)
                Text(
                    AppStrings.current.schoolLinksVendorNote,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
            SectionDivider(0.dp, 0.dp)
            CollapsedSection(
                title = SCHOOL_LINKS_TROUBLESHOOT_TITLE,
                expanded = troubleOpen,
                onToggle = { troubleOpen = !troubleOpen },
            ) {
                Text(
                    SCHOOL_LINKS_TROUBLESHOOT_BODY,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
        }
    }
}

/**
 * 「自动识别剪贴板」卡：和默认打开并列的另一件事，不依赖系统授权，有自己的开关（默认关）。
 * 开关在标题行右侧，整张卡只讲剪贴板识别，不和默认打开的授权状态混在一起。
 */
@Composable
private fun ClipboardCard(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
) {
    SolidCard(Modifier.fillMaxWidth()) {
        SwitchPreference(
            AppStrings.current.schoolLinksAutoClipboard, enabled, onEnabledChange, Modifier.semantics { contentDescription = AppStrings.current.schoolLinksAutoClipboard },
            summary = if (enabled) CLIPBOARD_LINK_EFFECT_ON else CLIPBOARD_LINK_EFFECT_OFF,
        )
        Text(CLIPBOARD_LINK_EFFECT, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), DzhzTheme.colors.muted, style = DzhzTheme.type.note)
    }
}

/** 顶部入口：粘贴 / 输入校园链接，直接打开。 */
@Composable
private fun OpenLinkCard(
    input: String,
    onInputChange: (String) -> Unit,
    error: String?,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
) {
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(AppStrings.current.schoolLinksPasteTitle, Modifier.padding(bottom = 12.dp), style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
            TextField(
                value = input,
                onValueChange = onInputChange,
                label = AppStrings.current.schoolLinksPasteLabel,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onSubmit() }),
                trailingIcon = if (input.isNotEmpty()) {
                    {
                        AppIconButton(onClick = onClear, modifier = Modifier.padding(end = 8.dp)) {
                            Icon(Icons.Default.Close, contentDescription = AppStrings.current.schoolLinksClearInput)
                        }
                    }
                } else null,
                error = error,
            )
            Spacer(Modifier.height(12.dp))
            PillButton(
                text = AppStrings.current.schoolLinksOpenLink,
                onClick = onSubmit,
                primary = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 卡内默认折叠的说明项：整行可点，箭头指示展开 / 收起。 */
@Composable
private fun CollapsedSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = ExpandRow(title, expanded, onToggle, contentPadding = PaddingValues(vertical = 10.dp)) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
private fun StepLine(index: String, text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            index,
            style = DzhzTheme.type.small,
            fontWeight = FontWeight.Bold,
            color = DzhzTheme.colors.accent,
        )
        Text(
            text,
            style = DzhzTheme.type.small,
            color = DzhzTheme.colors.muted,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun VendorRow(name: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            name,
            style = DzhzTheme.type.note,
            fontWeight = FontWeight.SemiBold,
            color = DzhzTheme.colors.ink,
        )
        Text(
            detail,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
    }
}
