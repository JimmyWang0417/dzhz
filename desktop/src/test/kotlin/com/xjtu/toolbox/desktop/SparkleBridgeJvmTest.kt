package com.xjtu.toolbox.desktop

import kotlin.test.Test
import kotlin.test.assertFalse

/** 未嵌入 Sparkle.framework（测试 / 开发运行 / 非 macOS）时，桥接必须安全回退为未激活。 */
class SparkleBridgeJvmTest {

    @Test
    fun `未内嵌 Sparkle 时保持未激活且所有操作安全无副作用`() {
        assertFalse(SparkleBridge.isActive)
        assertFalse(SparkleBridge.start())
        assertFalse(SparkleBridge.isActive)
        assertFalse(SparkleBridge.automaticallyChecksForUpdates())
        SparkleBridge.checkForUpdates()
        SparkleBridge.setAutomaticallyChecksForUpdates(true)
        assertFalse(SparkleBridge.isActive)
    }
}
