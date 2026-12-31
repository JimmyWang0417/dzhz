package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.core.l10n.CoreStrings

internal data class PluginHostReminder(val deadlineMs: Long, val title: String, val text: String)

/** Host-owned capabilities. This does not load code, validate packages or grant web access.
 * All lifecycle calls run on the UI thread. The host supplies a stable, unique notification slot.
 */
internal class PluginHostBindings(
    private val read: (String, Int) -> ByteArray?,
    private val replace: (String, ByteArray) -> Unit,
    private val remove: (String) -> Unit,
    private val focus: (String, Long?) -> Unit = PluginQuietRequests::setFocusUntilMs,
    private val reminder: (Int, PluginHostReminder?, PluginHostReminder?, Boolean) -> Unit,
    private val stateLimit: Int = V2_STATE_LIMIT,
) {
    init {
        require(stateLimit > 0)
    }
    private val sessions = mutableMapOf<String, Session>()
    val activeIds: Set<String> get() = sessions.keys.toSet()
    val activeSlots: Set<Int> get() = sessions.values.map { it.noticeId }.toSet()

    private fun stateKey(id: String) = "bundled-$id.json"

    fun bind(id: String, noticeId: Int): Session {
        require(PLUGIN_ID_PATTERN.matches(id))
        require(noticeId in 0x500000..0x5fffff)
        sessions[id]?.let {
            require(it.noticeId == noticeId)
            return it
        }
        require(sessions.values.none { it.noticeId == noticeId })
        return Session(id, noticeId).also { sessions[id] = it }
    }

    inner class Session internal constructor(internal val id: String, internal val noticeId: Int) {
        // Retain the original private namespace. Callers cannot supply a path.
        private val stateKey = stateKey(id)

        private fun checkActive() = check(sessions[id] === this) { CoreStrings.current.pluginSessionEnded }

        fun readState(): ByteArray? {
            checkActive()
            return read(stateKey, stateLimit)
        }

        fun writeState(bytes: ByteArray) {
            checkActive()
            require(bytes.size <= stateLimit) { CoreStrings.current.pluginStateLimitExceeded }
            replace(stateKey, bytes)
        }

        fun setFocusUntilMs(untilMs: Long?) {
            checkActive()
            focus(id, untilMs)
        }

        fun syncReminder(next: PluginHostReminder?, completed: PluginHostReminder? = null, dismiss: Boolean = false) {
            checkActive()
            reminder(noticeId, next, completed, dismiss)
        }
    }

    /** Revocation precedes cleanup, so a late callback cannot rearm a cancelled reminder.
     * A disabled session retains its private state. Uninstall also removes it.
     */
    fun revoke(session: Session, uninstall: Boolean = false) {
        if (sessions[session.id] !== session) return
        retire(session.id, uninstall)
    }

    /** Also works after a restart, when no code for the previous package is active. */
    fun retire(id: String, uninstall: Boolean = false) {
        require(PLUGIN_ID_PATTERN.matches(id))
        val session = sessions.remove(id)
        try {
            focus(id, null)
        } finally {
            try {
                if (session != null) reminder(session.noticeId, null, null, true)
            } finally {
                if (uninstall) remove(stateKey(id))
            }
        }
    }

    companion object {
        const val V2_STATE_LIMIT = 4096
        const val V3_STATE_LIMIT = 1024 * 1024
        const val STATE_LIMIT = V2_STATE_LIMIT
    }
}
