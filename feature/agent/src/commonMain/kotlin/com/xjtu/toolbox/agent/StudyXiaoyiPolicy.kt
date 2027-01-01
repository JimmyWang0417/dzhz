package com.xjtu.toolbox.agent

/**
 * Pure policy for external scene-triggered study nudges (e.g., system assistant automation).
 *
 * Privacy invariant: this policy never accepts, stores, or logs third-party app
 * identifiers. Cooldown is global across all external scene triggers.
 */
class StudyXiaoyiPolicy(
    private var enabled: Boolean = false,
    private var state: State = State(),
) {
    enum class Reason {
        DISABLED,
        COOLDOWN,
        INVALID_INTENT,
    }

    sealed class Decision {
        data class Show(
            val message: String,
            val autoDismissAtMs: Long,
            val nextCooldownAtMs: Long,
        ) : Decision()

        data class Ignore(val reason: Reason) : Decision()
    }

    data class State(
        val lastTriggeredAtMs: Long? = null,
        val lineIndex: Int = -1,
    )

    fun isEnabled(): Boolean = enabled

    fun setEnabled(value: Boolean) {
        enabled = value
    }

    fun currentState(): State = state

    fun evaluate(intentName: String, nowMs: Long): Decision {
        if (intentName != INTENT_NAME) return Decision.Ignore(Reason.INVALID_INTENT)
        if (!enabled) return Decision.Ignore(Reason.DISABLED)

        val last = state.lastTriggeredAtMs
        if (last != null) {
            val elapsed = nowMs - last
            if (elapsed in 0 until COOLDOWN_MS) {
                return Decision.Ignore(Reason.COOLDOWN)
            }
        }

        val lines = StudyReminder.lines
        val nextIndex = (state.lineIndex.coerceAtLeast(-1) + 1) % lines.size
        state = State(lastTriggeredAtMs = nowMs, lineIndex = nextIndex)
        return Decision.Show(
            message = lines[nextIndex],
            autoDismissAtMs = nowMs + AUTO_DISMISS_MS,
            nextCooldownAtMs = nowMs + COOLDOWN_MS,
        )
    }

    fun shouldDismiss(shownAtMs: Long, nowMs: Long): Boolean =
        nowMs - shownAtMs >= AUTO_DISMISS_MS

    companion object {
        const val INTENT_NAME = "StudyNudge"
        const val INTENT_VERSION = "1.0.0"
        const val COOLDOWN_MS = 300_000L
        const val AUTO_DISMISS_MS = 5_000L
    }
}
