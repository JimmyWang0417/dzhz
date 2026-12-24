package com.xjtu.toolbox.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** [IdentityMonitors] 的跨平台单测：验证按对象身份登记、可重入与异常释放。 */
class IdentityMonitorsTest {

    private data class Token(val id: String)

    @Test
    fun releasesMonitorAfterNormalExitAndException() {
        val monitors = IdentityMonitors()
        val key = Any()
        assertEquals(0, monitors.size)
        val result = monitors.withLock(key) {
            assertEquals(1, monitors.size)
            42
        }
        assertEquals(42, result)
        assertEquals(0, monitors.size)

        assertFailsWith<IllegalStateException> {
            monitors.withLock(key) {
                assertEquals(1, monitors.size)
                error("boom")
            }
        }
        assertEquals(0, monitors.size)
    }

    @Test
    fun tracksLocksByIdentityAndSupportsReentrancy() {
        val monitors = IdentityMonitors()
        val first = Token("same")
        val second = Token("same")
        monitors.withLock(first) {
            assertEquals(1, monitors.size)
            monitors.withLock(first) {
                assertEquals(1, monitors.size)
                monitors.withLock(second) {
                    assertEquals(2, monitors.size)
                }
                assertEquals(1, monitors.size)
            }
            assertEquals(1, monitors.size)
        }
        assertEquals(0, monitors.size)
    }
}
