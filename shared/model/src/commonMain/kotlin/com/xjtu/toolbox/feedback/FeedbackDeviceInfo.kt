package com.xjtu.toolbox.feedback

/** A single preview or submission. No device identifier, account, or log access. */
class FeedbackDeviceInfo(val model: String, val system: String)

class FeedbackDeviceDiagnostics(
    private val version: String,
    private val read: () -> FeedbackDeviceInfo,
) {
    private fun collect(enabled: Boolean): FeedbackDeviceInfo? {
        if (!enabled) return null
        return runCatching(read).getOrNull()
    }

    fun preview(enabled: Boolean): String? = collect(enabled)?.let(::describe)

    fun prepare(text: String, enabled: Boolean): FeedbackFormPayload {
        val device = collect(enabled)
        // Never fall back to a platform's ambient metadata when the form owns consent.
        return FeedbackFormPayload(text, device?.let(::describe), device ?: FeedbackDeviceInfo("", ""))
    }

    private fun describe(info: FeedbackDeviceInfo): String = buildList {
        add("应用版本 $version")
        if (info.model.isNotBlank()) add("机型 ${info.model}")
        if (info.system.isNotBlank()) add("系统版本 ${info.system}")
    }.joinToString("\n")
}

/** Only this transient payload, never the persisted ticket, contains the attachment. */
class FeedbackFormPayload(text: String, details: String?, val device: FeedbackDeviceInfo? = null) {
    val content = if (details == null) text else "$text\n\n———— 诊断信息 ————\n$details"
}
