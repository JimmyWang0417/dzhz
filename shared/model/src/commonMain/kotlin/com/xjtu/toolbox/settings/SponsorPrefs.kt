package com.xjtu.toolbox.settings

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.keyValueStore

/** 投喂小岱在本机记的东西：「我的」里的入口看过没有、上次填的称呼、哪个月已经投满。 */
object SponsorPrefs {
    private const val KEY_SEEN = "seen"
    private const val KEY_FULL_MONTH = "full_month"
    private val store by lazy { keyValueStore("sponsor_hint") }

    /** 「我的」里的入口只出现一次，之后只在设置里。 */
    var seen: Boolean
        get() = store.getBoolean(KEY_SEEN, false)
        set(value) = store.putBoolean(KEY_SEEN, value)

    /** 官网说过已满的那个月（北京时间 `YYYY-MM`），没有就是空的；之后读不到官网时靠它判断。 */
    var fullMonth: String
        get() = store.getString(KEY_FULL_MONTH).orEmpty()
        set(value) = store.putString(KEY_FULL_MONTH, value)

    /** 感谢名单上的称呼，各账号分开记。 */
    var name: String
        get() = store.getString(nameKey()).orEmpty()
        set(value) = store.putString(nameKey(), value)

    private fun nameKey() = "name_" + AccountContext.safeSuffix()

    private var open = false

    /** 从「我的」点过来：进设置后直接打开投喂面板。 */
    fun requestOpen() { open = true }

    /** 有没有要打开的；取一次就清掉。 */
    fun takeOpen(): Boolean = open.also { open = false }
}
