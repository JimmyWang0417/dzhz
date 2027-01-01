package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.StudyXiaoyiPolicy
import com.xjtu.toolbox.platform.keyValueStore

/**
 * HarmonyOS bridge for Xiaoyi Scene study nudges (`InsightIntent` / `StudyNudge`).
 *
 * Persists only the user's enabled toggle. Third-party app IDs are never stored or logged.
 */
internal object HarmonyStudyTrigger {
    private const val STORE_NAME = "study_xiaoyi_prefs"
    private const val KEY_ENABLED = "enabled"

    private val store by lazy { keyValueStore(STORE_NAME) }
    private val policy = StudyXiaoyiPolicy(enabled = false)

    fun enabled(): Boolean {
        val saved = store.getBoolean(KEY_ENABLED, false)
        policy.setEnabled(saved)
        return saved
    }

    suspend fun setEnabled(value: Boolean): Boolean {
        val synced = try {
            Host.call("studyXiaoyiSync", if (value) "1" else "0") == "1"
        } catch (_: HostError) {
            false
        }
        if (synced) {
            policy.setEnabled(value)
            store.putBoolean(KEY_ENABLED, value)
        }
        return synced
    }

    suspend fun syncToHost(): Boolean = setEnabled(enabled())

    suspend fun shareIntent(): Boolean = try {
        Host.call("studyXiaoyiShare", "") == "1"
    } catch (_: HostError) {
        false
    }
}
