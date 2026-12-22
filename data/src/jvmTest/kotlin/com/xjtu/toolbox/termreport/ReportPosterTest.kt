package com.xjtu.toolbox.termreport

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReportPosterTest {
    @Test fun semesterAndYearEmbedOfflineLauncherIconInPoster() {
        val svg = "data:image/svg+xml;base64,PHN2Zy8+"
        val png = "data:image/png;base64,iVBORw0KGgo="
        for (icon in listOf(svg, png)) {
            val qr = posterQrSvg(icon)
            assertContains(qr, "<image href=\"$icon\"")
            assertContains(demoTermReport().toHtml(logoDataUri = icon), qr)
            assertContains(demoYearReport().toHtml(logoDataUri = icon), qr)
        }
    }

    @Test fun missingIconKeepsTheCentralModules() {
        val full = posterQrSvg(null)
        assertFalse("<image" in full)
        fun modules(qr: String) = qr.substringBefore("/>").count { it == 'M' }
        assertTrue(modules(full) > modules(posterQrSvg("data:image/svg+xml;base64,PHN2Zy8+")))
        assertContains(demoTermReport().toHtml(), full)
        assertContains(demoYearReport().toHtml(), full)
    }
}
