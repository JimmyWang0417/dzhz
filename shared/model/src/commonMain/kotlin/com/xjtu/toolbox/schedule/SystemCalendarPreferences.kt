package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/** Opaque system identifier, display name and account label. */
data class SystemCalendarSource(val id: String, val name: String, val account: String)

/** Preferences shared by the schedule, home and the application's calendar settings. */
class SystemCalendarPreferences(
    private val store: KeyValueStore = keyValueStore("system_calendar"),
    private val onChanged: () -> Unit = {},
) {
    var enabled: Boolean
        get() = store.getBoolean("enabled", false)
        set(value) {
            store.putBoolean("enabled", value)
            onChanged()
        }

    var showInWidget: Boolean
        get() = store.getBoolean("show_in_widget", false)
        set(value) {
            store.putBoolean("show_in_widget", value)
            onChanged()
        }

    var shareWithAgent: Boolean
        get() = store.getBoolean("share_with_agent", false)
        set(value) {
            store.putBoolean("share_with_agent", value)
            onChanged()
        }

    var selectedCalendars: Set<String>
        get() = store.getStringSet("selected_calendars").orEmpty()
        set(value) {
            store.putStringSet("selected_calendars", value)
            onChanged()
        }

    var hiddenCalendars: Set<String>
        get() = store.getStringSet("hidden_calendars").orEmpty()
        set(value) {
            store.putStringSet("hidden_calendars", value)
            onChanged()
        }
}
