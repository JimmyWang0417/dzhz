package com.xjtu.toolbox.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.adaptive.readableWidth
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.overScrollVertical
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.SemanticColors
import io.github.dzhz.ui.theme.strong

/**
 * 「校园链接」（#1056）跨平台功能页：
 * 1. 顶部「粘贴链接，直接打开」——一个输入框，粘贴 / 输入校园链接直接交给内置浏览器；
 * 2. 「默认打开校园链接」——平台支持域名授权状态时显示完整授权卡，否则显示平台说明（如 HarmonyOS App Linking）；
 * 3. 「自动识别剪贴板」——仅在平台传入开关回调时展示。
 *
 * @param onOpen 把校验通过的校园网址交给导航层（会以 `Browser(url, external = true)` 打开）
 * @param readSummary 读取系统域名授权状态；null 表示当前平台不支持读取域名授权状态
 * @param onOpenSettings 跳系统设置；null 时隐藏设置按钮
 * @param clipboardEnabled 剪贴板识别开关当前值
 * @param onClipboardEnabledChange 拨动开关；null 时隐藏剪贴板识别卡片
 * @param platformNote 不支持系统域名接管检测时的平台说明（如 HarmonyOS App Linking）
 */
@Composable
fun SchoolLinksScreen(
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    readSummary: (() -> SchoolLinksSummary)? = null,
    onOpenSettings: (() -> Unit)? = null,
    clipboardEnabled: Boolean = false,
    onClipboardEnabledChange: ((Boolean) -> Unit)? = null,
    platformNote: String? = null,
) {
    val strings = CampusStrings.current
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var summary by remember(readSummary != null) { mutableStateOf(readSummary?.invoke()) }
    if (readSummary != null) {
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            summary = readSummary()
        }
    }

    fun submit() {
        when (val parsed = parseSchoolLinkInput(input)) {
            is SchoolLinkInput.Invalid -> error = parsed.message
            is SchoolLinkInput.Open -> {
                error = null
                if (readSummary != null) {
                    val fresh = readSummary()
                    summary = fresh
                    if (fresh.status != SchoolLinksStatus.ACTIVE) {
                        showBriefMessage(strings.schoolLinksOpenedToast)
                    }
                }
                onOpen(parsed.url)
            }
        }
    }

    PageScaffold(
        title = strings.schoolLinksTitle,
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
                val currentSummary = summary
                if (currentSummary != null) {
                    DefaultOpenCard(
                        summary = currentSummary,
                        onOpenSettings = onOpenSettings,
                        platformNote = platformNote,
                    )
                } else if (!platformNote.isNullOrBlank()) {
                    PlatformNoteCard(
                        note = platformNote,
                        onOpenSettings = onOpenSettings,
                    )
                }
                if (onClipboardEnabledChange != null) {
                    ClipboardCard(
                        enabled = clipboardEnabled,
                        onEnabledChange = onClipboardEnabledChange,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PlatformNoteCard(
    note: String,
    onOpenSettings: (() -> Unit)?,
) {
    val strings = CampusStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Language,
                    contentDescription = null,
                    tint = DzhzTheme.colors.accent,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    strings.schoolLinksDefaultOpen,
                    style = DzhzTheme.type.small.strong,
                    fontWeight = FontWeight.Bold,
                    color = DzhzTheme.colors.ink,
                )
            }
            Text(
                note,
                style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted,
            )
            if (onOpenSettings != null) {
                PillButton(
                    text = schoolLinksCopy(SchoolLinksSummary(SchoolLinksStatus.UNKNOWN)).actionLabel,
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * 「默认打开校园链接」卡：系统授权状态 + 效果说明 + 去系统设置，以及收在同一张卡里的折叠说明。
 */
@Composable
private fun DefaultOpenCard(
    summary: SchoolLinksSummary,
    onOpenSettings: (() -> Unit)?,
    platformNote: String?,
) {
    val strings = CampusStrings.current
    val copy = schoolLinksCopy(summary)
    val active = summary.status == SchoolLinksStatus.ACTIVE
    val tone = if (active) SemanticColors.current.success else SemanticColors.current.warning
    var stepsOpen by remember { mutableStateOf(false) }
    var vendorsOpen by remember { mutableStateOf(false) }
    var troubleOpen by remember { mutableStateOf(false) }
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
                    strings.schoolLinksDefaultOpen,
                    style = DzhzTheme.type.small.strong,
                    fontWeight = FontWeight.Bold,
                    color = DzhzTheme.colors.ink,
                )
            }
            Spacer(Modifier.height(6.dp))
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
            if (!platformNote.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    platformNote,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
            if (onOpenSettings != null) {
                Spacer(Modifier.height(12.dp))
                PillButton(
                    text = copy.actionLabel,
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            CollapsedSection(
                title = strings.schoolLinksHowToEnable,
                expanded = stepsOpen,
                onToggle = { stepsOpen = !stepsOpen },
            ) {
                StepLine("1", strings.schoolLinksStep1)
                StepLine("2", strings.schoolLinksStep2)
                StepLine("3", strings.schoolLinksStep3)
                StepLine("4", strings.schoolLinksStep4)
                Text(
                    strings.schoolLinksFallbackPath,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
            SectionDivider(0.dp, 0.dp)
            CollapsedSection(
                title = strings.schoolLinksVendorsTitle,
                expanded = vendorsOpen,
                onToggle = { vendorsOpen = !vendorsOpen },
            ) {
                VendorRow(strings.schoolLinksVendorSamsung, strings.schoolLinksVendorSamsungDesc)
                VendorRow(strings.schoolLinksVendorXiaomi, strings.schoolLinksVendorXiaomiDesc)
                VendorRow(strings.schoolLinksVendorHuawei, strings.schoolLinksVendorHuaweiDesc)
                VendorRow(strings.schoolLinksVendorOppo, strings.schoolLinksVendorOppoDesc)
                VendorRow(strings.schoolLinksVendorVivo, strings.schoolLinksVendorVivoDesc)
                Text(
                    strings.schoolLinksVendorNote,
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
 */
@Composable
private fun ClipboardCard(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
) {
    val strings = CampusStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        SwitchPreference(
            strings.schoolLinksAutoClipboard,
            enabled,
            onEnabledChange,
            Modifier.semantics { contentDescription = strings.schoolLinksAutoClipboard },
            summary = if (enabled) strings.schoolLinksClipboardNoteOn else strings.schoolLinksClipboardNoteOff,
        )
        Text(
            strings.schoolLinksClipboardDescOn,
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            DzhzTheme.colors.muted,
            style = DzhzTheme.type.note,
        )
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
    val strings = CampusStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                strings.schoolLinksPasteTitle,
                Modifier.padding(bottom = 12.dp),
                style = DzhzTheme.type.body,
                fontWeight = FontWeight.SemiBold,
            )
            TextField(
                value = input,
                onValueChange = onInputChange,
                label = strings.schoolLinksPasteLabel,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onSubmit() }),
                trailingIcon = if (input.isNotEmpty()) {
                    {
                        AppIconButton(onClick = onClear, modifier = Modifier.padding(end = 8.dp)) {
                            Icon(Icons.Default.Close, contentDescription = strings.schoolLinksClearInput)
                        }
                    }
                } else null,
                error = error,
            )
            Spacer(Modifier.height(12.dp))
            PillButton(
                text = strings.schoolLinksOpenLink,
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
    Column(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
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
