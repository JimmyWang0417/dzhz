package com.xjtu.toolbox.lms

import com.xjtu.toolbox.notification.REMINDER_PREFERENCES
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot

/** 消息页只读。由 ReminderState 写入，和本机的提醒开关、代次一起更新。 */
class LmsReminderPreferences(private val store: KeyValueStore = keyValueStore(REMINDER_PREFERENCES)) {
    val filterCompletedLms: Boolean
        get() = store.withFreshSnapshot { store.getBoolean(FILTER_COMPLETED, false) }

    companion object {
        const val FILTER_COMPLETED = "filter_completed_lms"
    }
}
