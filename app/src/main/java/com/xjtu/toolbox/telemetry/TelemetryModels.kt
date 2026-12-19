package com.xjtu.toolbox.telemetry

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

internal const val TELEMETRY_EVENT_APP_ACTIVE = "app_active"
internal const val TELEMETRY_EVENT_OPT_OUT = "opt_out"
internal const val TELEMETRY_PLATFORM_ANDROID = "android"

/**
 * 第一方遥测的最小线上协议（v1）。
 *
 * 只承载事件名、发生时间和白名单属性；不包含账号、学号、设备型号或任何使用内容。
 * 阶段 1 只接收：
 * - app_active：已允许统计的安装每天一条活跃，按北京时间自然日和安装 ID 去重；
 * - opt_out：选择「暂不开启」或关闭统计时的一条状态声明，不带业务属性，不计入活跃。
 * 服务端由 app_active/opt_out 维护同一安装 ID 的当前同意状态；之后重新允许沿用同一 ID。
 */
@Serializable
internal data class TelemetryEvent(
    val id: String,
    val name: String,
    @SerialName("occurred_at") val occurredAt: String,
    val props: Map<String, String> = emptyMap(),
)

@Serializable
internal data class TelemetryBatch(
    @SerialName("schema_version") val schemaVersion: Int,
    val platform: String,
    @SerialName("install_id") val installId: String,
    @SerialName("version_name") val versionName: String,
    @SerialName("version_code") val versionCode: Int,
    val channel: String,
    val events: List<TelemetryEvent>,
)

@Serializable
internal data class TelemetryForgetRequest(
    @SerialName("install_id") val installId: String,
)

internal data class TelemetryVersionInfo(
    val versionName: String,
    val versionCode: Int,
    val channel: String,
)

/**
 * 正式版、预览包和 CI 的 Dev 包都只有明确同意后才上报，并分别落到不同渠道。
 * 普通本地 debug（无预览后缀）即使被调试也不发送，避免开发机污染任何渠道的数据。
 */
internal fun telemetryAvailableFor(debug: Boolean, preview: Boolean, baseUrl: String): Boolean =
    baseUrl.isNotBlank() && (!debug || preview)

internal fun telemetryChannelFor(debug: Boolean, preview: Boolean, devApp: Boolean): String = when {
    debug || devApp -> "dev"
    preview -> "beta"
    else -> "release"
}

internal enum class TelemetryConsent(val wireValue: String) {
    ENABLED("enabled"),
    DISABLED("disabled");

    companion object {
        fun parse(raw: String?): TelemetryConsent? = when (raw) {
            ENABLED.wireValue -> ENABLED
            DISABLED.wireValue -> DISABLED
            else -> null
        }
    }
}
