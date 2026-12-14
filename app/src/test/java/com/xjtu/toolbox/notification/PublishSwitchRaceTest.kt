package com.xjtu.toolbox.notification

import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.dev.DemoOptions
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** #885：发布方核对通过后、发出之前切号，切号要等这次发布结束；此后旧账号的结果不再发。 */
class PublishSwitchRaceTest {
    @Test fun `核对通过后切号插不进发布，切号后旧结果被拦`() {
        val owns = DemoOptions.captureNormalSession()
        val checked = CountDownLatch(1)
        val switcher = thread {
            checked.await()
            SessionManager.advanceSwitchEpoch()
        }
        var ownedWhenPosted = false
        DemoOptions.publishIfCurrent(DemoOptions.generation) {
            assertTrue(owns())
            checked.countDown()
            switcher.join(300)
            ownedWhenPosted = owns()
        }
        switcher.join()
        assertTrue("发布途中被切号插队", ownedWhenPosted)

        var postedAfterSwitch = false
        DemoOptions.publishIfCurrent(DemoOptions.generation) { if (owns()) postedAfterSwitch = true }
        assertFalse(postedAfterSwitch)
    }
}
