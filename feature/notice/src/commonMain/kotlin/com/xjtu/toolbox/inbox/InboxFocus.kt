package com.xjtu.toolbox.inbox

import kotlin.concurrent.Volatile

/** 别处（小岱的气泡）想让收纳页一打开就停在「消息」栏、并打开这一条。放一次、取一次。 */
object InboxFocus {
    @Volatile private var pending: String? = null

    /** [id] 是 [InboxItem.id]；同一组折叠的消息给哪条都行。 */
    fun request(id: String) { pending = id }

    fun take(): String? = pending.also { pending = null }
}
