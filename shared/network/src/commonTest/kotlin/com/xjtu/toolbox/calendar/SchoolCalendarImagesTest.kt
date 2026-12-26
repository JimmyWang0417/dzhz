package com.xjtu.toolbox.calendar

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SchoolCalendarImagesTest {
    @Test
    fun retainsPageOrderAndInfersYearsFromOriginals() {
        val images = SchoolCalendarImages.parse(
            """
            <a href="../index.htm"><img src="../images/logo.png"></a>
            <a href="../2026-2027.jpg"><img src="/__local/a.jpg"></a>
            <a href="../2025-2026-new.png"><img src="/__local/b.png"></a>
            <a href="../2025-2026-new.png"><img src="/__local/b.jpg"></a>
            <a href="http://jwc.xjtu.edu.cn/__local/6/B2/x.jpg"><img src="/__local/c.jpg"></a>
            <a href="http://jwc.xjtu.edu.cn/__local/D/AA/y.png" title="2022-2023学年校历"><img src="/__local/d.png"></a>
            """.trimIndent()
        )
        assertEquals(
            listOf(
                SchoolCalendarImage("2026-2027", "https://dean.xjtu.edu.cn/2026-2027.jpg"),
                SchoolCalendarImage("2025-2026", "https://dean.xjtu.edu.cn/2025-2026-new.png"),
                SchoolCalendarImage("2024-2025", "https://jwc.xjtu.edu.cn/__local/6/B2/x.jpg"),
                SchoolCalendarImage("2022-2023", "https://jwc.xjtu.edu.cn/__local/D/AA/y.png"),
            ),
            images,
        )
    }

    @Test
    fun anImageElsewhereStillCountsAsItsYear() {
        val images = SchoolCalendarImages.parse(
            """
            <a href="https://news.xjtu.edu.cn/2026-2027.jpg"><img src="a.jpg"></a>
            <a href="https://cdn.example.com/x.jpg"><img src="b.jpg"></a>
            <a href="https://cdn.example.com/x.jpg"><img src="b2.jpg"></a>
            <a href="/y.jpg"><img src="c.jpg"></a>
            """.trimIndent()
        )
        assertEquals(listOf("2026-2027", "2024-2025"), images.map { it.year })
    }

    @Test
    fun infersLeadingUnknownYearsFromTheFirstKnownOne() {
        val images = SchoolCalendarImages.inferYears(
            listOf(SchoolCalendarImage(null, "a"), SchoolCalendarImage("2025-2026", "b")),
        )
        assertEquals("2026-2027", images[0].year)
        assertEquals("image/png", SchoolCalendarImage("2025-2026", "https://x/y.PNG").mimeType)
        assertEquals("西安交通大学校历 2026-2027.jpg", SchoolCalendarImage("2026-2027", "https://x/2026-2027.jpg").fileName)
    }

    @Test
    fun usesTheOriginalPowerOfTwoSamplingForPreviews() {
        assertEquals(1, SchoolCalendarImages.previewSample(4600))
        assertEquals(2, SchoolCalendarImages.previewSample(4800))
        assertEquals(4, SchoolCalendarImages.previewSample(11_000))
    }

    @Test
    fun acceptsSchoolOriginalsWithQueriesAndRejectsOtherOriginsAndFormats() {
        val url = SchoolCalendarImages.imageUrl("//JWC.xjtu.edu.cn/__local/year.PNG?v=2#viewer")
        assertEquals("https://jwc.xjtu.edu.cn/__local/year.PNG?v=2", url)
        assertEquals("西安交通大学校历 2026-2027.png", SchoolCalendarImage("2026-2027", url!!).fileName)
        listOf(
            "//example.com/x.png", "https://jwc.xjtu.edu.cn:444/x.png", "https://user@jwc.xjtu.edu.cn/x.png",
            "https://jwc.xjtu.edu.cn.example.com/x.png", "https://jwc.xjtu.edu.cn/x.svg", "data:image/png,png",
        ).forEach { assertNull(SchoolCalendarImages.imageUrl(it), it) }
    }
}
