package com.xjtu.toolbox.web

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** PWA在这一端能在测试浏览器里验的那几件。 */
class WebPwaTest {

    @Test
    fun `Service Worker 与系统通知在这一份部署里都在`() {
        assertTrue(WebPwa.serviceWorkerSupported(), "localhost 上 navigator.serviceWorker 应当在")
        assertTrue(WebPwa.notificationSupported(), "localhost 上 Notification 应当在")
        assertTrue(
            WebPwa.notificationPermission() in setOf("default", "granted", "denied"),
            "Notification.permission 应当是一个真值，实际是「${WebPwa.notificationPermission()}」",
        )
    }

}
