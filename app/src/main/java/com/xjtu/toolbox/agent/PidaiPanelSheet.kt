package com.xjtu.toolbox.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import com.xjtu.toolbox.ui.components.PidaiChip
import com.xjtu.toolbox.ui.components.PidaiPageContext
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import com.xjtu.toolbox.ui.glass.LocalContainerTopInset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.PidaiComposer
import com.xjtu.toolbox.ui.components.PidaiPanel
import com.xjtu.toolbox.ui.components.PidaiPanelScope
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.components.reportBottomDock

/**
 * 大半屏里先出来的「这一页的面板」：上面是页面登记的面板正文，底下常驻一条转进对话的输入框。
 * 一开口就转成对话、带上面板这次的数据和结果；面板有了结果，输入框上方多一句推荐问法（[PidaiPanel.ask]），
 * 点一下就问。头部右边的「直接聊」跳过面板进空白对话。
 */
@Composable
internal fun PidaiPanelSheet(
    panel: PidaiPanel,
    onClose: () -> Unit,
    /** 转进对话；[text] 为 null 是「直接聊」。 */
    onChat: (text: String?) -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf("") }
    val chat by rememberUpdatedState(onChat)
    val close by rememberUpdatedState(onClose)
    val scope = remember(panel) {
        PidaiPanelScope(
            close = { close() },
            trailing = { TextLink(text = "直接聊", onClick = { chat(null) }, chevron = true) },
        )
    }
    val surface = MiuixTheme.colorScheme.surface
    // 没有顶栏：面板把手那一截在滚动内容外面让出，正文不从把手底下滚过（见 LocalContainerTopInset）
    Column(Modifier.fillMaxSize().padding(top = LocalContainerTopInset.current)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    // 「直接聊」自带 10dp 内边距：右边少留这么多，它的字才和下面的内容右对齐
                    .padding(start = 20.dp, end = 10.dp, top = 6.dp),
            ) {
                Box(Modifier.padding(end = 10.dp)) { panel.content(scope) }
                Spacer(Modifier.height(24.dp))
            }
            // 滚到输入框上面的内容渐隐进面板底色，不是被一刀切掉半行
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(20.dp)
                    .background(Brush.verticalGradient(listOf(surface.copy(alpha = 0f), surface))),
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                // 面板底部的输入栏同样会让剪贴板消息条压住：把顶边报给 BottomDock，消息条抬到它上方（审核 #1131）
                .reportBottomDock()
                .imePadding()
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 有结果了才有东西可问
            if (PidaiPageContext.panelChat() != null) PidaiChip(panel.ask, onClick = { chat(panel.ask) })
            PidaiComposer(
                value = draft,
                onValueChange = { draft = it },
                placeholder = "接着问小岱…",
                onSubmit = { chat(draft.trim()) },
                submitIcon = Icons.Filled.ArrowUpward,
                submitLabel = "发给小岱",
                submitEnabled = draft.isNotBlank(),
            )
        }
    }
}
