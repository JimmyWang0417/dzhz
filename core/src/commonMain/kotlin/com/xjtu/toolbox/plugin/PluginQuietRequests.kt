package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot

/** App-wide requests shared with the notification worker. Stores only plugin IDs and epoch milliseconds. */
object PluginQuietRequests {
    fun setFocusUntilMs(pluginId: String, untilMs: Long?) =
        PluginQuietStore(keyValueStore("plugin_quiet_requests")).set(pluginId, untilMs)

    internal fun retainOwners(owners: Set<String>) =
        PluginQuietStore(keyValueStore("plugin_quiet_requests")).retainOwners(owners)

    fun focusUntilMs(nowMs: Long): Long? = runCatching {
        PluginQuietStore(keyValueStore("plugin_quiet_requests")).read(nowMs)
    }.getOrNull()
}

internal class PluginQuietStore(private val store: KeyValueStore) {
    fun set(pluginId: String, untilMs: Long?) = store.withFreshSnapshot {
        if (untilMs == null) store.remove(pluginId)
        else store.putStringDurably(pluginId, untilMs.toString())
    }

    fun retainOwners(owners: Set<String>) = store.withFreshSnapshot {
        for (id in store.keys() - owners) store.remove(id)
    }

    fun read(nowMs: Long): Long? = store.withFreshSnapshot {
        var latest: Long? = null
        for (key in store.keys()) {
            val until = store.getString(key)?.toLongOrNull()
            if (until == null || until <= nowMs) store.remove(key)
            else latest = maxOf(latest ?: until, until)
        }
        latest
    }
}
