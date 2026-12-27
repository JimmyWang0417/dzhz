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
    }

    @Test
    fun markerDoesNotAffectPlaceholderParity() {
        val plain = L10nTemplateParser.parse("Failed: {message}", "t").params
        val tbd = L10nTemplateParser.parse("Failed: {message}(?)", "t").params
        assertEquals(plain, tbd)
    }

    @Test
    fun generatedTableExposesTbdCountsAndKeepsMarkerVerbatim() {
        fun entry(key: String, zh: String, en: String?) = L10nEntry(
            key = key,
            identifier = L10nCodegen.toKotlinIdentifier(key),
            zh = L10nTemplateParser.parse(zh, "zh"),
            en = en?.let { L10nTemplateParser.parse(it, "en") },
            zhTbd = L10nTbd.isTbd(zh),
            enTbd = en?.let(L10nTbd::isTbd) ?: L10nTbd.isTbd(zh),
        )
        val code = L10nCodegen.renderFile(
            "p", "DemoStrings", "DemoStringsTable",
            listOf(entry("box", "岱宗盒", "Daizong Box(?)"), entry("plain", "确定", "OK")),
        )
        assertTrue("override fun tbdCount(language: ResolvedLanguage): Int" in code)
        assertTrue("ResolvedLanguage.ZH_CN -> 0" in code)
        assertTrue("ResolvedLanguage.EN -> 1" in code)
        assertTrue("\"Daizong Box(?)\"" in code)
    }
}
