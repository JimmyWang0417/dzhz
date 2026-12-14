package com.xjtu.toolbox.lms

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 学堂视频下载要和播放器带同样的 Origin / Referer（#907：能播、下载却 403）。 */
class LmsVideoHeadersTest {

    @Test
    fun `校内视频地址带上学堂的 Origin 和 Referer`() {
        val headers = lmsVideoRequestHeaders("https://rms-v5.xjtu.edu.cn/api/v1/preview/abc?previewToken=x")
        assertEquals("https://lms-new.xjtu.edu.cn", headers["Origin"])
        assertEquals("https://lms-new.xjtu.edu.cn/", headers["Referer"])
    }

    @Test
    fun `外站地址不带，带端口的校内地址照样带`() {
        assertTrue(lmsVideoRequestHeaders("https://video.example/a.mp4").isEmpty())
        assertTrue(lmsVideoRequestHeaders("https://evilxjtu.edu.cn/a.mp4").isEmpty())
        assertEquals(2, lmsVideoRequestHeaders("http://lms.xjtu.edu.cn:8080/v.mp4").size)
    }

    @Test
    fun `只有预览地址的回放可以下载，m3u8 不行`() {
        assertEquals("https://rms-v5.xjtu.edu.cn/p", LmsReplayVideo(downloadUrl = "https://rms-v5.xjtu.edu.cn/p").fileDownloadUrl)
        assertEquals(null, LmsReplayVideo(downloadUrl = "https://x.xjtu.edu.cn/a.m3u8?t=1").fileDownloadUrl)
    }
}
