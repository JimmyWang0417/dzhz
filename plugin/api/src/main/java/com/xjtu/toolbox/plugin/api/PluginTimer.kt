package com.xjtu.toolbox.plugin.api

/** 可选的计时能力。把 PluginEntry.create 收到的 PluginContext 安全转换为此接口后使用。 */
interface PluginTimerHost {
    /** 宿主当前是否获得系统勿扰访问权限。 */
    fun hasTimerDndAccess(): Boolean

    /**
     * 在指定 Unix 毫秒时间戳唤醒插件。每个插件只有一个计时任务，调用会替换已有任务。
     * focusDnd 为 true 且系统授权时，宿主在到期、取消、停用、卸载或更新插件时释放勿扰。
     * 在 IO 线程调用；返回 false 表示插件已失效、时间已过或无法保存排程。
     */
    fun scheduleTimer(endsAtMs: Long, focusDnd: Boolean): Boolean

    /** 取消计时和勿扰。在 IO 线程调用。 */
    fun cancelTimer(): Boolean
}

/** 需要后台到期回调的 Plugin 实例可选实现。无需打开 PluginPage。 */
interface PluginTimerListener {
    /**
     * 由宿主在后台线程调用，endsAtMs 是原定到期时刻。可在回调中排下一阶段。
     * 回调只应做短小的本地工作；应持久化自身状态并在页面恢复时处理可能错过的回调。
     */
    fun onTimerElapsed(endsAtMs: Long)
}
