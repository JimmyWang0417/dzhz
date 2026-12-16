package com.xjtu.toolbox.platform

/** 单调时钟（毫秒）。 */
expect fun elapsedRealtimeMs(): Long

/** 设备指纹的稳定字段（`XJTULogin.generateFpVisitorId` 的兜底路径用）。 */
expect fun stableDeviceFingerprintFields(): List<String>
