package com.xjtu.toolbox.jiaocai

import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStrings
import com.xjtu.toolbox.jiaocai1.Jiaocai1Page
import com.xjtu.toolbox.jiaocai1.Jiaocai1Paging
import com.xjtu.toolbox.jiaocai1.TextbookPenTool
import com.xjtu.toolbox.jiaocai1.localizedLabel
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JiaocaiL10nTest {
    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }

    @Test
    fun switchesBetweenZhAndEnWithPluralsAndPlaceholders() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        val zh = JiaocaiStrings.current
        assertEquals("教材", zh.screenTitle)
        assertEquals("教材全文", zh.libraryScreenTitle)
        assertEquals("查教材", zh.tabCatalog)
        assertEquals("书架", zh.tabShelf)
        assertEquals("全文库", zh.tabLibrary)
        assertEquals("3 本", zh.catalogResultCount(3))
        assertEquals("共 5 本", zh.shelfBookCount(5))
        assertEquals("共 12 条", zh.searchResultTotal(12))
        assertEquals("4 个子类", zh.subcategoryCount(4))
        assertEquals("第 2 / 10 页", zh.pageProgressWithTotal(2, 10))
        assertEquals("已将「高等数学」加入书架", zh.importPdfAdded("高等数学"))
        assertEquals("正文 · 第 12 页", zh.tocSectionItem(zh.pageTypeContent, 12))
        assertEquals("手写笔", TextbookPenTool.Ink.localizedLabel(zh))
        assertEquals("第 5 页", Jiaocai1Page(4, Jiaocai1Paging.TYPE_CONTENT, 5, "000005").localizedLabel(zh))

        AppLocale.overrideForTest(ResolvedLanguage.EN)
        val en = JiaocaiStrings.current
        assertEquals("Textbooks", en.screenTitle)
        assertEquals("Textbook Full Text", en.libraryScreenTitle)
        assertEquals("Catalog", en.tabCatalog)
        assertEquals("Bookshelf", en.tabShelf)
        assertEquals("Full-Text Library", en.tabLibrary)
        assertEquals("1 book", en.catalogResultCount(1))
        assertEquals("3 books", en.catalogResultCount(3))
        assertEquals("0 books", en.shelfBookCount(0))
        assertEquals("1 result", en.searchResultTotal(1))
        assertEquals("12 results", en.searchResultTotal(12))
        assertEquals("1 subcategory", en.subcategoryCount(1))
        assertEquals("4 subcategories", en.subcategoryCount(4))
        assertEquals("Page 2 / 10", en.pageProgressWithTotal(2, 10))
        assertEquals("Added \"Calculus\" to bookshelf", en.importPdfAdded("Calculus"))
        assertEquals("Body · Page 12", en.tocSectionItem(en.pageTypeContent, 12))
        assertEquals("Pen", TextbookPenTool.Ink.localizedLabel(en))
        assertEquals("Page 5", Jiaocai1Page(4, Jiaocai1Paging.TYPE_CONTENT, 5, "000005").localizedLabel(en))
    }

    @Test
    fun friendlyErrorUiTextFollowsActiveLanguage() {
        val err = FriendlyError.uiText(RuntimeException("boom")) { JiaocaiStrings.of(it).actionSearch }
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        assertTrue("搜索失败" in err.resolve())
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        assertTrue("Failed to search" in err.resolve())
    }

    @Test
    fun tbdEntriesAreTrackedPerLanguage() {
        assertEquals(0, JiaocaiStrings.tbdCount(ResolvedLanguage.ZH_CN))
        assertFalse(JiaocaiStrings.hasTbd(ResolvedLanguage.ZH_CN))
        assertEquals(1, JiaocaiStrings.tbdCount(ResolvedLanguage.EN))
        assertTrue(JiaocaiStrings.hasTbd(ResolvedLanguage.EN))
        assertTrue("Xiaodai" in JiaocaiStrings.of(ResolvedLanguage.EN).askAgentDefault)
    }
}
