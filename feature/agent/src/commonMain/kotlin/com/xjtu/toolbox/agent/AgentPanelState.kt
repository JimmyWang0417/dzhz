package com.xjtu.toolbox.agent

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 对话画在一张可伸缩的卡片里时（安卓：底栏变成的输入框），卡片和对话页之间互通的几件事。
 * 卡片收到最小时只露出输入栏，这时不画对话和顶栏。
 */
@Stable
class AgentPanelState(isBar: () -> Boolean = { true }) {
    /** 只露着输入栏。直接看卡片此刻的高矮，不另存一份：存了要靠界面重画才更新，漏一次对话就整块不画。 */
    val collapsed by derivedStateOf(isBar)

    /** 输入栏一共多高（像素，含上方的附件和提示条）：卡片收到最小时就是这么高。由对话页写。 */
    var composerHeight by mutableIntStateOf(0)

    /** 请输入框取焦点、弹出键盘。输入框取到就清掉，再次组合时不会重来一遍。 */
    var focusRequested by mutableStateOf(false)

    /** 收起过几次：开着时说的话，识别完已经收起了就作废。由卡片加。 */
    var closings = 0

    /** 这次收起不是用户自己关的：没发出去的话留到下次。由卡片写，收完就清。 */
    var keepDraft = false

    /** 留着的那句是在改哪条会话的上一句，和那句话本身；null = 是条新消息。由对话页写和取。 */
    internal var keptEdit: Pair<String?, String>? = null

    /** 设置页开着：卡片不能收到只剩输入栏。由对话页写。 */
    var pinned by mutableStateOf(false)

    /** 对话页要更多地方：[full] 铺满，否则展开到够看回答。由卡片接上。 */
    var expand: (full: Boolean) -> Unit = {}
}

/** 不在卡片里（小岱页、桌面、浏览器）时为 null。 */
val LocalAgentPanel = staticCompositionLocalOf<AgentPanelState?> { null }
