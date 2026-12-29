package com.xjtu.toolbox.agent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.singletonState

/**
 * 屁岱主动提醒。
 *
 * - 全部本地模板，不调模型。
 * - 一次只说一件事。
 * - 闲话只填空：没有可行动提醒时才说，单独冷却，不挡上课/余额。
 * - 闲话全文必须露出来，不许省略号。
 */
data class ProactiveMessage(
    val id: String,
    val text: String,
    val prompt: String = "",
    val fullReveal: Boolean = false,
    val chatterLineId: String? = null,
    /** 生日祝福那一句：祝的是哪一次生日，展示后记「已祝福」。 */
    val birthdayOf: kotlinx.datetime.LocalDate? = null,
    /** 只说一次的闲话（[ChatterLine.once]）：展示后记下，不再说。 */
    val chatterOnce: String? = null,
    /**
     * 非空则点击打开此路由，不进屁岱。
     * 气泡在说一件 App 里已经有页面的事（通知原文、加餐券、签到）时走这一支。
     */
    val openRoute: AppRoute? = null,
    /**
     * 进屁岱时附给模型的本地快照（不进聊天气泡）。
     * 只说明「用户点的是哪件事」以及当时已知字段；缺的不要编，完整数据仍调工具。
     */
    val eventSnapshot: String? = null,
    /**
     * 这个气泡在说的、收纳里也有一份的那几条。点开气泡就等于看过，收纳里要跟着标已读，
     * 否则红点还挂着、用户要再点一遍（见 [com.xjtu.toolbox.inbox.InboxStore.acknowledge]）。
     */
    val inboxIds: List<String> = emptyList(),
    val inboxCategory: String? = null,
    /** 气泡文字截短前的完整调课摘要哈希。 */
    val scheduleChangeHash: Int? = null,
) {
    companion object {
        const val MAX_CHARS = 24
    }
}

/**
 * 气泡的**产生位**和**展示位**不在同一棵子树：文案要靠余额、下节课、新成绩算出来，
 * 这些状态都在首页 HomeTab 里；而气泡现在挂在底栏屁岱头顶，属于 Scaffold 层。
 * 两边之间只差一个 message，为它把首页那一大坨状态提升到 Scaffold 不划算，
 * 用一个进程内单例中转。
 */
object ProactiveBubbleHost {
    var message by singletonState { mutableStateOf<ProactiveMessage?>(null) }

    /**
     * 自动冒泡的抑制开关。用户正待在屁岱这一页时置 true。
     *
     * 人都已经在跟它聊天了，再让它从底栏探出头说句不相干的闲话，既遮挡输入框也很怪。
     * 只挡自动的那一路；用户主动点按钮逗它照常回应。
     */
    var autoSuppressed by singletonState { mutableStateOf(false) }

    /**
     * 待在屁岱页时点底栏屁岱，闲话不从底栏冒泡（会挡住输入框），而是交给首屏的屁岱说：
     * 首屏读这一句替换它的问候第二行，[heroPokes] 每戳一次 +1，让它翻个跟头。
     * 这样首屏问候和底栏气泡也不会同时各说一句，显得重复。
     */
    var heroLine by singletonState { mutableStateOf<String?>(null) }
    var heroPokes by singletonState { mutableIntStateOf(0) }

    fun clear() {
        message = null
    }
}
