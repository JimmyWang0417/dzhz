package com.xjtu.toolbox.plugin

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.input.appCombinedClickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.glassSource
import io.github.dzhz.ui.glass.glassTop
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.rememberPageGlass
import io.github.dzhz.ui.glass.reportScrollToTopBar
import io.github.dzhz.ui.glass.withoutTop
import io.github.dzhz.ui.input.appSinkFeedback
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import io.github.dzhz.ui.controls.Switch
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.feedback.overScrollVertical
import io.github.dzhz.ui.glass.toPaddingValues
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 「允许小岱调用」的二级页：上面一个总开关，下面每个工具一行（长按看 definition）。
 *
 * 总开关关掉时下面整块收起——单项设置不丢，重新打开还是原样。
 */
@Composable
internal fun PluginToolsScreen(
    pluginId: String,
    onBack: () -> Unit,
    demo: Boolean = PluginOverlay.listDemo,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember { PluginManager.get(context) }
    val glass = rememberPageGlass()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    var preview by remember { mutableStateOf<PluginToolManifest?>(null) }

    val record = (if (demo) demoRecords() else manager.records).firstOrNull { it.id == pluginId }
    if (!demo) LaunchedEffect(Unit) { manager.refresh() }

    PageScaffold(
        title = record?.manifest?.name ?: AppStrings.current.pluginToolsTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        if (record == null) {
            EmptyState(
                title = AppStrings.current.pluginRemovedTitle,
                subtitle = AppStrings.current.pluginRemovedSub,
                modifier = Modifier.padding(page.toPaddingValues()),
            )
            return@PageScaffold
        }
        // 位置要报给顶栏：只靠嵌套滚动估，往下滑时估计值先归零，内容还压在顶栏下面模糊就没了
        val scrollState = io.github.dzhz.ui.glass.rememberReportedScrollState(scrollBehavior)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .reportScrollToTopBar(scrollState, scrollBehavior)
                .verticalScroll(scrollState)
                .overScrollVertical()
                .padding(top = page.top + 6.dp, bottom = 24.dp),
        ) {
            SettingsCard {
                SwitchPreference(
                    title = AppStrings.current.pluginAllowAgentTitle,
                    summary = AppStrings.current.pluginAllowAgentDesc,
                    checked = record.toolsEnabled,
                    onCheckedChange = { on ->
                        if (!demo) scope.launch { manager.setToolsEnabled(record.id, on) }
                    },
                )
            }

            // 总开关关着 → 整块收起
            AnimatedVisibility(
                visible = record.toolsEnabled,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                SettingsCard(Modifier.padding(top = 8.dp)) {
                    record.manifest.tools.forEach { tool ->
                        ToolRow(
                            tool = tool,
                            checked = tool.name !in record.disabledTools,
                            onToggle = {
                                if (!demo) {
                                    scope.launch {
                                        manager.setToolEnabled(
                                            record.id,
                                            tool.name,
                                            tool.name in record.disabledTools,
                                        )
                                    }
                                }
                            },
                            onLongPress = { preview = tool },
                        )
                    }
                }
            }
        }

        // 挂在本页 Scaffold 里：Overlay 系列靠它的 popup host 渲染
        preview?.let { tool ->
            ToolDefinitionSheet(tool = tool, onDismiss = { preview = null })
        }
    }
}

/** 一行工具：名字 + 描述 + 右侧开关；长按看 definition。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolRow(
    tool: PluginToolManifest,
    checked: Boolean,
    onToggle: () -> Unit,
    onLongPress: () -> Unit,
) {
    val description = tool.definition["function"]?.jsonObject
        ?.get("description")?.jsonPrimitive?.content.orEmpty()
    PreferenceItem(
        title = tool.name,
        summary = description,
        // PreferenceItem 的 onClick 不带长按，自己挂 combinedClickable，按压反馈照它用下沉
        modifier = Modifier.appCombinedClickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = appSinkFeedback(),
            onClick = onToggle,
            onLongClick = onLongPress,
        ),
        onClick = null,
        trailing = {
            Switch(checked = checked, onCheckedChange = { onToggle() })
        },
    )
}

/** 工具的 definition 原文：只读输入框，方便选中复制。 */
@Composable
private fun ToolDefinitionSheet(tool: PluginToolManifest, onDismiss: () -> Unit) {
    RoundSheet(
        halfFirst = false,
        show = true,
        title = tool.name,
        onDismissRequest = onDismiss,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            Text(
                text = AppStrings.current.pluginLongPressCopyHint,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
            Spacer(Modifier.height(12.dp))
            TextField(
                value = PrettyJson.encodeToString(
                    kotlinx.serialization.json.JsonObject.serializer(),
                    tool.definition,
                ),
                onValueChange = {},
                readOnly = true,
                label = "definition",
                singleLine = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 360.dp),
            )
        }
    }
}

/** 只用来把 definition 排版好看一点。 */
private val PrettyJson = Json { prettyPrint = true }
