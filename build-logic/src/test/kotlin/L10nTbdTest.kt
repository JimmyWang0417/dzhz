import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class L10nTbdTest {
    @Test
    fun detectsTrailingMarkerWithOrWithoutSpace() {
        assertTrue(L10nTbd.isTbd("Daizong Box(?)"))
        assertTrue(L10nTbd.isTbd("Foo (?)"))
        assertTrue(L10nTbd.isTbd("Foo (?)  "))
        assertFalse(L10nTbd.isTbd("Foo"))
        assertFalse(L10nTbd.isTbd("(?) Foo"))
        assertFalse(L10nTbd.isTbd(""))
        // 说明性文案中提及 "(?)" 不应被误判为待定译文
        assertFalse(L10nTbd.isTbd("Entries marked \"(?)\" are tentative terms."))
    }

    @Test
    fun detectsAndCompilesInlineMarkers() {
        assertTrue(L10nTbd.hasInlineTbd("Hold [?Xiaodai?] to speak"))
        assertTrue(L10nTbd.isTbd("Hold [?Xiaodai?] to speak"))
        assertEquals("Hold Xiaodai (?) to speak", L10nTbd.compile("Hold [?Xiaodai?] to speak"))

        val multi = "Switch between [?Classic Xiaodai?] and [?Dafeiyu?]."
        assertTrue(L10nTbd.isTbd(multi))
        assertEquals("Switch between Classic Xiaodai (?) and Dafeiyu (?).", L10nTbd.compile(multi))

        // 空白或空内容不视为待定标记，保持原样，且不应跨段吞掉后续标记
        assertFalse(L10nTbd.isTbd("[??]"))
        assertFalse(L10nTbd.isTbd("[?   ?]"))
        assertFalse(L10nTbd.isTbd("[??] [??]"))
        assertEquals("[??]", L10nTbd.compile("[??]"))
        assertEquals("[?   ?]", L10nTbd.compile("[?   ?]"))
        assertEquals("[??] [??]", L10nTbd.compile("[??] [??]"))
        assertTrue(L10nTbd.isTbd("[??] [?X?]"))
        assertEquals("[??] X (?)", L10nTbd.compile("[??] [?X?]"))

        // 传统尾标保持原样
        assertEquals("Daizong Box(?)", L10nTbd.compile("Daizong Box(?)"))
    }

    @Test
    fun markerDoesNotAffectPlaceholderParity() {
        val plain = L10nTemplateParser.parse("Failed: {message}", "t").params
        val trailingTbd = L10nTemplateParser.parse(L10nTbd.compile("Failed: {message}(?)"), "t").params
        val inlineTbd = L10nTemplateParser.parse(L10nTbd.compile("[?Sync {message}?]: ok"), "t").params
        assertEquals(plain, trailingTbd)
        assertEquals(plain, inlineTbd)
    }

    @Test
    fun generatedTableExposesTbdCountsAndCompilesInlineMarkers() {
        fun entry(key: String, zh: String, en: String?) = L10nEntry(
            key = key,
            identifier = L10nCodegen.toKotlinIdentifier(key),
            zh = L10nTemplateParser.parse(L10nTbd.compile(zh), "zh"),
            en = en?.let { L10nTemplateParser.parse(L10nTbd.compile(it), "en") },
            zhTbd = L10nTbd.isTbd(zh),
            enTbd = en?.let(L10nTbd::isTbd) ?: L10nTbd.isTbd(zh),
        )
        val code = L10nCodegen.renderFile(
            "p", "DemoStrings", "DemoStringsTable",
            listOf(
                entry("box", "岱宗盒", "Daizong Box(?)"),
                entry("orb", "按住小岱说话", "Hold [?Xiaodai?] to speak"),
                entry("note", "带“(?)”的是待定译文", "Entries marked \"(?)\" are tentative"),
                entry("plain", "确定", "OK"),
            ),
        )
        assertTrue("override fun tbdCount(language: ResolvedLanguage): Int" in code)
        assertTrue("ResolvedLanguage.ZH_CN -> 0" in code)
        assertTrue("ResolvedLanguage.EN -> 2" in code)
        assertTrue("\"Daizong Box(?)\"" in code)
        assertTrue("\"Hold Xiaodai (?) to speak\"" in code)
    }
}
