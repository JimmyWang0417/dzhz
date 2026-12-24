package com.xjtu.toolbox.platform

import kotlinx.cinterop.ExperimentalForeignApi
import platform.posix.CLOCK_MONOTONIC_RAW
import platform.posix.clock_gettime_nsec_np

/**
 * iOS 侧安全存储占位实现。
 * 真实 Keychain 接入归属 #1184，由 @yibinlin6 接入。
 */
actual fun secureKeyValueStore(name: String, legacyFallbackName: String?): KeyValueStore =
    throw NotImplementedError("iOS 侧钥匙串由 #1184 @yibinlin6 接入")

/** 清除指定密文存储，待 #1184 Keychain 接入。 */
actual fun wipeSecureStore(name: String): Unit =
    throw NotImplementedError("iOS 侧钥匙串由 #1184 @yibinlin6 接入")

/** iOS 单调时钟（毫秒）。`systemUptime` 在手机休眠时会停，会话有效期会被算长，所以取休眠时照走的那一个。 */
@OptIn(ExperimentalForeignApi::class)
actual fun elapsedRealtimeMs(): Long =
    (clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW.toUInt()) / 1_000_000uL).toLong()

/** iOS 设备指纹兜底种子字段。 */
actual fun stableDeviceFingerprintFields(): List<String> = listOf("iOS")
