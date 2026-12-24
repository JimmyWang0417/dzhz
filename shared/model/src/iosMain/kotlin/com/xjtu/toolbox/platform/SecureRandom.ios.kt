@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault

/** iOS：`SecRandomCopyBytes` 取 32 位随机数，拒绝采样削掉取模偏差（与 wasm 版同思路）。 */
actual fun secureRandomInt(bound: Int): Int {
    require(bound > 0) { "bound 必须为正" }
    val range = 0x1_0000_0000L
    val limit = range - range % bound
    while (true) {
        val r = memScoped {
            val v = alloc<UIntVar>()
            val rc = SecRandomCopyBytes(kSecRandomDefault, 4.convert(), v.ptr)
            check(rc == 0) { "SecRandomCopyBytes 失败：$rc" }
            v.value.toLong()
        }
        if (r < limit) return (r % bound).toInt()
    }
}
