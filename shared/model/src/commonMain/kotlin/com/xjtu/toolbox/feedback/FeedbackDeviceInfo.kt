package com.xjtu.toolbox.feedback

/** 单次预览或提交使用的设备诊断信息；不包含设备标识、账号或日志。 */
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
        // 表单拥有用户同意控制权时，绝不回退读取平台环境元数据。
        return FeedbackFormPayload(text, device?.let(::describe), device ?: FeedbackDeviceInfo("", ""))
    }

    private fun describe(info: FeedbackDeviceInfo): String = buildList {
        add("应用版本 $version")
        if (info.model.isNotBlank()) add("机型 ${info.model}")
        if (info.system.isNotBlank()) add("系统版本 ${info.system}")
    }.joinToString("\n")
}

/** 只有该临时载荷包含诊断附件，落盘工单绝不保存这些内容。 */
class FeedbackFormPayload(text: String, details: String?, val device: FeedbackDeviceInfo? = null) {
    val content = if (details == null) text else "$text\n\n———— 诊断信息 ————\n$details"
}
