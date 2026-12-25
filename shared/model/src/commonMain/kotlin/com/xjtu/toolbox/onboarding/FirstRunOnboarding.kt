package com.xjtu.toolbox.onboarding

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.settings.SettingsStore

/** 首次同意协议后的账号引导。两份存储都是应用级的，切换账号时不清除。 */
class FirstRunOnboarding(
    private val settings: SettingsStore = SettingsStore(),
    private val store: KeyValueStore = keyValueStore("onboarding"),
) {
    /** 从协议的同意回调调用，返回后再放行主界面。 */
    fun acceptEula() = synchronizedBlock(lock) {
        if (!settings.hasAcceptedAnyEula && !isDone) {
            // 先落盘，避免同意协议后、恢复完成前退出导致下次冷启漏掉引导。
            store.putStringDurably(KEY_PENDING, "true")
        }
        settings.eulaAccepted = true
    }

    /** 恢复成功才消费首启机会。已有凭据同样消费，以免登出以后再触发。 */
    fun consumeAccountsRedirect(restoreReady: Boolean, hasCredentials: Boolean): Boolean =
        synchronizedBlock(lock) {
            if (!restoreReady || !settings.eulaAccepted || isDone || store.getString(KEY_PENDING) != "true") {
                return@synchronizedBlock false
            }

            // 先持久化消费结果。即使进程在写旧版 done 标记前退出，下次也不会再跳。
            store.putStringDurably(KEY_PENDING, null)
            markDone()
            !hasCredentials
        }

    val isDone: Boolean
        get() = store.getBoolean(KEY_DONE, false)

    fun markDone() {
        store.putBoolean(KEY_DONE, true)
    }

    private companion object {
        val lock = Any()
        const val KEY_DONE = "done"
        const val KEY_PENDING = "first_run_pending"
    }
}
