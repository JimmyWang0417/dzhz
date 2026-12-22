package com.xjtu.toolbox.auth

import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/** An explicit network change invalidates the observation before this check. */
fun campusVerdictFresh(checkedAtMs: Long, nowMs: Long): Boolean =
    checkedAtMs > 0L && nowMs >= checkedAtMs && nowMs - checkedAtMs < 10 * 60_000L

/** The server verdict alone. An inconclusive response must not force either access mode. */
internal object CampusNetworkCheck {
    const val URL = "https://ywtb.xjtu.edu.cn/portal-api/v2/service/networkCheck"
    const val TIMEOUT_MS = 4_000L

    fun forcedOnCampus(mode: String): Boolean? = when (mode) {
        SettingsStore.NETWORK_DIRECT -> true
        SettingsStore.NETWORK_VPN -> false
        else -> null
    }

    fun onCampus(body: String): Boolean? {
        val json = runCatching { body.safeParseJsonObject() }.getOrNull() ?: return null
        if ((json["code"] as? JsonPrimitive)?.intOrNull != 0) return null
        val data = json["data"] as? JsonPrimitive ?: return null
        val on = data.booleanOrNull ?: data.intOrNull?.let { it != 0 } ?: return null
        return on
    }
}
