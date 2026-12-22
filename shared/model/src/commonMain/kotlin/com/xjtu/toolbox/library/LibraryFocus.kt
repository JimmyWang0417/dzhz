package com.xjtu.toolbox.library

import com.xjtu.toolbox.account.AccountContext
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 别处（屁岱的座位卡片、首页扫桌面二维码）想让图书馆页一打开就定位到某个区域。放一次、取一次。
 * 带 [Target.seatId] 时，区域加载完会弹出这个座位的预约确认（扫码的场景）；
 * [Target.pick] 时只选中这个座位、提示用户手动确认，也不替用户切校区（首页「上次预约」推荐，#461）。
 *
 * 扫码请求跟随所在窗口的导航栈，不写入历史或持久化。小岱的区域提示沿用进程内信箱。
 */
object LibraryFocus {
    data class Target(val campusId: String, val areaCode: String, val seatId: String? = null, val pick: Boolean = false)

    /** Bind both ends before asynchronous work. An outgoing map cannot drain the new account's request. */
    class Owner {
        private val epoch = AccountContext.switchEpoch
        private val account = AccountContext.activeAccountId
        fun current() = epoch == AccountContext.switchEpoch && account == AccountContext.activeAccountId
    }

    class Request(private val target: Target, private val owner: Owner = Owner()) {
        fun current() = owner.current()

        internal fun resolve(): Target? = target.takeIf { current() }
    }

    class Inbox {
        private val pending = MutableStateFlow<Request?>(null)

        fun publish(request: Request) {
            if (request.current()) pending.value = request
        }

        fun clear() { pending.value = null }

        fun take(owner: Owner): Target? {
            while (true) {
                val next = pending.value ?: return null
                if (!owner.current()) return null
                if (pending.compareAndSet(next, null)) return next.resolve()?.takeIf { owner.current() }
            }
        }

        /** StateFlow replays a scan that arrived during login or while restoring the map. */
        suspend fun observe(owner: Owner, visible: () -> Boolean, receive: (Target) -> Unit) {
            pending.collect { if (it != null && visible()) take(owner)?.let(receive) }
        }
    }

    private val suggestions = Inbox()
    fun request(target: Target) = suggestions.publish(Request(target))
    fun take(owner: Owner): Target? = suggestions.take(owner)
}
