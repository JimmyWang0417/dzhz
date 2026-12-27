package com.xjtu.toolbox.notification

/** [ReminderState]（共享的开关与去重游标）的 Android 入口：存储文件与键名都在那边，这里只转发。 */
internal object ReminderStore {
    const val DEFAULT_ENABLED = false

    private val state by lazy { ReminderState() }

    var filterCompletedLms: Boolean
        get() = state.filterCompletedLms
        set(value) { state.filterCompletedLms = value }

    fun isEnabled(kind: ReminderKind): Boolean = state.isEnabled(kind)

    fun setEnabled(kind: ReminderKind, value: Boolean) = state.setEnabled(kind, value)

    fun isBaselined(kind: ReminderKind): Boolean = state.isBaselined(kind)

    fun setBaselined(kind: ReminderKind) = state.setBaselined(kind)

    fun hasSeen(kind: ReminderKind, id: String): Boolean = state.hasSeen(kind, id)

    fun markSeen(kind: ReminderKind, ids: Collection<String>) = state.markSeen(kind, ids)

    fun forget(kind: ReminderKind, ids: Collection<String>) = state.forget(kind, ids)

    fun seen(kind: ReminderKind): List<String> = state.seen(kind)
}
