package com.xjtu.toolbox.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.filled.ContentPaste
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.xjtu.toolbox.ui.components.Switch
import top.yukonga.miuix.kmp.basic.Text
import com.xjtu.toolbox.ui.components.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.components.overScrollVertical

/** 「自动识别剪贴板」卡片的主说明：效果 + 不阻塞启动。 */
internal const val CLIPBOARD_LINK_EFFECT =
    "进入盒子或切回盒子时，自动看看剪贴板里有没有校园链接，不拖慢启动。" +
        "发现有，主界面小岱会冒个泡；不在主界面或主界面开着半屏抽屉时，底部会弹一条消息条，点它直接用内置浏览器打开，带着统一认证登录态。" +
        "通过系统「默认打开」把链接交给盒子时不会再弹剪贴板提醒。"

/** 开关打开时的状态说明。 */
internal const val CLIPBOARD_LINK_EFFECT_ON =
    "已开启 · 只在盒子处于前台时读取，每次复制只提醒一次（重新复制同一条会再提醒），内容不会上传。"

/** 开关关闭时的状态说明（默认关）。 */
internal const val CLIPBOARD_LINK_EFFECT_OFF =
    "未开启 · 打开后才会读取剪贴板。"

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
                    showBriefMessage("已用内置浏览器打开。想让校园链接以后默认进这里：在本页点「去系统设置开启」")
                }
                onOpen(parsed.url)
            }
        }
    }

    PageScaffold(
        title = "校园链接",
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
    val divider = MiuixTheme.colorScheme.dividerLine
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
                    "默认打开校园链接",
                    style = MiuixTheme.textStyles.subtitle,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(6.dp))
            // 只讲默认打开这一件事；剪贴板识别在下一张卡里，两者互不依赖
            Text(
                SCHOOL_LINKS_EFFECT,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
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
                    style = MiuixTheme.textStyles.subtitle,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                copy.detail,
                style = MiuixTheme.textStyles.body2,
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

/**
 * 「自动识别剪贴板」卡：和默认打开并列的另一件事，不依赖系统授权，有自己的开关（默认关）。
 * 开关在标题行右侧，整张卡只讲剪贴板识别，不和默认打开的授权状态混在一起。
 */
@Composable
private fun ClipboardCard(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.ContentPaste,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "自动识别剪贴板",
                    style = MiuixTheme.textStyles.subtitle,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = enabled,
                    onCheckedChange = onEnabledChange,
                    modifier = Modifier.semantics { contentDescription = "自动识别剪贴板" },
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                CLIPBOARD_LINK_EFFECT,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (enabled) CLIPBOARD_LINK_EFFECT_ON else CLIPBOARD_LINK_EFFECT_OFF,
                style = MiuixTheme.textStyles.footnote1,
                color = if (enabled) {
                    SemanticColors.current.success.foreground
                } else {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                },
            )
        }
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
                "粘贴或输入 xjtu.edu.cn 的校园链接，直接用内置浏览器打开。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(12.dp))
            TextField(
                value = input,
                onValueChange = onInputChange,
                label = "校园链接（如 jwxt.xjtu.edu.cn）",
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
