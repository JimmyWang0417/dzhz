package com.xjtu.toolbox.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.adaptive.readableWidth
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.rememberReportedScrollState
import com.xjtu.toolbox.ui.theme.SemanticColors
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 「学校链接」（#1056）独立功能页：不是设置页里的一行。
 *
 * 顶部一个输入框：粘贴或输入学校链接直接交给内置浏览器打开（辅助入口）；
 * 下面一张状态卡：当前系统授权状态、效果说明、去系统设置开启的按钮；
 * 开启步骤、各厂商入口差异、「开关打不开」的排查都收在这张卡里，默认折叠，不再各占一张卡。
 * 不做首启强引导——用户自己打开这一页才会看到这些。
 *
 * @param onOpen 把校验通过的学校网址交给导航层（会以 `Browser(url, external = true)` 打开）
 * @param stateReader 读系统授权状态；默认问 `DomainVerificationManager`，单测可注入
 * @param settingsOpener 跳系统设置；默认走 [openAppLinksSettings] 的回退链，单测可注入
 */
@Composable
fun SchoolLinksScreen(
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    stateReader: (android.content.Context) -> SchoolLinksSummary = ::readSchoolLinksSummary,
    settingsOpener: (android.content.Context) -> Boolean = { openAppLinksSettings(it) },
) {
    val context = LocalContext.current
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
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
                    showBriefMessage("已用内置浏览器打开。想让学校链接以后默认进这里：在本页点「去系统设置开启」")
                }
                onOpen(parsed.url)
            }
        }
    }

    PageScaffold(
        title = "学校链接",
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
                StatusCard(
                    summary = summary,
                    onOpenSettings = { settingsOpener(context) },
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 顶部输入框：粘贴 / 输入学校链接，直接打开。 */
@Composable
private fun OpenLinkCard(
    input: String,
    onInputChange: (String) -> Unit,
    error: String?,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Language,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "粘贴链接，直接打开",
                    style = MiuixTheme.textStyles.subtitle,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "粘贴或输入 xjtu.edu.cn 的网址，直接用内置浏览器打开。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(12.dp))
            TextField(
                value = input,
                onValueChange = onInputChange,
                label = "学校链接（如 jwxt.xjtu.edu.cn）",
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onSubmit() }),
                trailingIcon = if (input.isNotEmpty()) {
                    {
                        IconButton(onClick = onClear, modifier = Modifier.padding(end = 8.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "清空输入")
                        }
                    }
                } else null,
            )
            if (error != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    error,
                    color = MiuixTheme.colorScheme.error,
                    style = MiuixTheme.textStyles.footnote1,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onSubmit,
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("打开链接", color = MiuixTheme.colorScheme.onPrimary)
            }
        }
    }
}

/**
 * 当前授权状态 + 效果说明 + 去系统设置，以及收在同一张卡里的折叠说明。
 *
 * 用户一眼必须知道的（现在是什么状态、开启后有什么效果、去哪儿开）常显；
 * 开启步骤、厂商差异、开关打不开的排查默认折叠——需要的人自己点开，不把整页堆满字。
 */
@Composable
private fun StatusCard(
    summary: SchoolLinksSummary,
    onOpenSettings: () -> Unit,
) {
    val copy = schoolLinksCopy(summary)
    val active = summary.status == SchoolLinksStatus.ACTIVE
    val tone = if (active) SemanticColors.current.success else SemanticColors.current.warning
    var stepsOpen by remember { mutableStateOf(false) }
    var vendorsOpen by remember { mutableStateOf(false) }
    var troubleOpen by remember { mutableStateOf(false) }
    val divider = MiuixTheme.colorScheme.dividerLine
    Card(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (active) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = tone.foreground,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "当前状态",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                copy.title,
                style = MiuixTheme.textStyles.subtitle,
                fontWeight = FontWeight.Bold,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                copy.detail,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(10.dp))
            // 功能效果直接写在卡里，不再单开「开启后会怎样」卡片
            Text(
                SCHOOL_LINKS_EFFECT,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onOpenSettings,
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(copy.actionLabel, color = MiuixTheme.colorScheme.onPrimary)
            }
            Spacer(Modifier.height(4.dp))
            HorizontalDivider(color = divider)
            CollapsedSection(title = "怎么开启", expanded = stepsOpen, onToggle = { stepsOpen = !stepsOpen }) {
                StepLine("1", "点上面的按钮进入系统设置。")
                StepLine("2", "打开「打开支持的链接」（有的系统叫「默认打开」）。")
                StepLine("3", "把 xjtu.edu.cn 和 *.xjtu.edu.cn 都交给岱宗盒子；只开总开关不够。")
                StepLine("4", "返回本页，状态会自动刷新。")
                Text(
                    "找不到入口：设置 → 应用 → 岱宗盒子 → 默认打开。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            HorizontalDivider(color = divider)
            CollapsedSection(title = "不同手机的入口和叫法", expanded = vendorsOpen, onToggle = { vendorsOpen = !vendorsOpen }) {
                VendorRow("三星（One UI）", "部分 Android 12 机型「默认打开」页会闪退，本应用改跳到「按域名管理链接」：找到 xjtu.edu.cn，选中岱宗盒子。")
                VendorRow("小米 / 红米", "应用信息 → 默认打开 → 打开支持的链接；部分版本在「应用管理 → 默认应用」里。")
                VendorRow("华为", "应用信息 → 默认打开 → 打开支持的链接；部分 HarmonyOS / EMUI 只在「默认应用」里给总开关。")
                VendorRow("OPPO / 一加 / realme", "应用信息 → 默认打开 → 打开支持的链接；部分 ColorOS 只在「默认应用」里给总开关。")
                VendorRow("vivo / iQOO", "应用信息 → 默认打开 → 打开支持的链接；部分 OriginOS 叫「关联启动」或只给总开关。")
                Text(
                    "多数系统要在列表里逐条选中 xjtu.edu.cn 和 *.xjtu.edu.cn，只开总开关不生效；只有总开关、没有域名列表的系统，打开它即可。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            HorizontalDivider(color = divider)
            CollapsedSection(
                title = SCHOOL_LINKS_TROUBLESHOOT_TITLE,
                expanded = troubleOpen,
                onToggle = { troubleOpen = !troubleOpen },
            ) {
                Text(
                    SCHOOL_LINKS_TROUBLESHOOT_BODY,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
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
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onToggle)
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.size(20.dp),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun StepLine(index: String, text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            index,
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.primary,
        )
        Text(
            text,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun VendorRow(name: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            name,
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
        )
        Text(
            detail,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}
