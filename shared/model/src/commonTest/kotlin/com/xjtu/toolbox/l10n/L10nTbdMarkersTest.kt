package com.xjtu.toolbox.l10n

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class L10nTbdMarkersTest {
    private val s = L10nTbdMarkers.START
    private val e = L10nTbdMarkers.END

    @Test
    fun plainTextFastPathReturnsUntouched() {
        val plain = "Hello world"
        assertFalse(L10nTbdMarkers.containsTbdMarkers(plain))
        assertSame(plain, L10nTbdMarkers.strip(plain))
        assertEquals(ParsedTbdText(plain, emptyList()), L10nTbdMarkers.parse(plain))
    }

    @Test
    fun parsesSingleAndMultipleRanges() {
        val single = "Hold ${s}Xiaodai${e} to speak"
        assertTrue(L10nTbdMarkers.containsTbdMarkers(single))
        assertEquals("Hold Xiaodai to speak", L10nTbdMarkers.strip(single))
        assertEquals(
            ParsedTbdText("Hold Xiaodai to speak", listOf(TbdRange(5, 12))),
            L10nTbdMarkers.parse(single),
        )

        val multi = "Switch ${s}Classic Xiaodai${e} and ${s}Dafeiyu${e}."
        assertEquals(
            ParsedTbdText(
                "Switch Classic Xiaodai and Dafeiyu.",
                listOf(TbdRange(7, 22), TbdRange(27, 34)),
            ),
            L10nTbdMarkers.parse(multi),
        )
    }

    @Test
    fun ignoresMalformedEmptyOrNestedMarkers() {
        assertEquals(ParsedTbdText("abc", emptyList()), L10nTbdMarkers.parse("${s}abc"))
        assertEquals(ParsedTbdText("abc", emptyList()), L10nTbdMarkers.parse("abc${e}"))
        assertEquals(ParsedTbdText("ab", emptyList()), L10nTbdMarkers.parse("a${s}${e}b"))
        assertEquals(
            ParsedTbdText("ab c", listOf(TbdRange(0, 2))),
            L10nTbdMarkers.parse("${s}a${s}b${e} c"),
        )
    }
}
