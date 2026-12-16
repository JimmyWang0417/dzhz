@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.platform

import kotlinx.cinterop.*
import platform.posix.*

actual fun elapsedRealtimeMs(): Long = memScoped {
    val stamp = alloc<timespec>()
    check(clock_gettime(CLOCK_MONOTONIC, stamp.ptr) == 0)
    stamp.tv_sec * 1000L + stamp.tv_nsec / 1_000_000L
}

// Account-specific CAS visitor IDs are managed by the shared client, never use a hardware ID.
actual fun stableDeviceFingerprintFields(): List<String> = emptyList()
