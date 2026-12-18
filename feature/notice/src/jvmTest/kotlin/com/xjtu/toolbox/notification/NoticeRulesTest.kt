package com.xjtu.toolbox.notification

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NoticeRulesTest {
    private var previousRoot: File? = null

    @BeforeTest fun setup() {
        previousRoot = keyValueStoreRootOverride
        keyValueStoreRootOverride = Files.createTempDirectory("notice-rules-").toFile()
    }

    @AfterTest fun teardown() {
        keyValueStoreRootOverride = previousRoot
    }

    @Test fun selectedFeedsHaveOneAccountScopedDefaultAndPreserveStoredOrder() {
        val first = NoticeRuleStore(noticePreferences("notice-a"))
        val second = NoticeRuleStore(noticePreferences("notice-b"))
        first.saveSources(linkedSetOf(NotificationSource.OA, NotificationSource.JWC))
        assertEquals(listOf(NotificationSource.OA, NotificationSource.JWC), first.sources().toList())
        assertEquals(setOf(NotificationSource.JWC), second.sources())
        noticePreferences("notice-a").putStringSet("sources", setOf("unknown"))
        assertEquals(setOf(NotificationSource.JWC), first.sources())
    }

    @Test fun wordsSplitOnCommonSeparators() {
        assertEquals(listOf("考试", "选课", "缓考", "讲座"), noticeRuleWords(" 考试，选课、缓考  讲座,考试 "))
    }

    @Test fun blockWinsAndOnlyNeedsAnyWord() {
        val rule = NoticeRule(only = "考试 选课", block = "研究生")
        assertTrue(rule.accepts("关于期末考试安排的通知"))
        assertTrue(rule.accepts("本科生选课说明"))
        assertFalse(rule.accepts("研究生考试报名"))
        assertFalse(rule.accepts("讲座预告"))
        assertTrue(NoticeRule(block = "招聘").accepts("任何不含屏蔽词的标题"))
        assertTrue(NoticeRule().isEmpty)
    }

    @Test fun suggestionsUseCampusPhrasesAndDistinctCachedTitles() {
        val title = "关于开展（2026年）教师育人能力提升专题培训与计算思维活动的通知"
        val candidates = suggestNoticeKeywords(title, listOf("计算思维讲堂招募", "计算思维项目报名"))
        assertTrue(listOf("教师", "育人", "专题培训", "计算思维").all { it in candidates })
        assertTrue(candidates.all(title::contains))
        assertEquals(
            listOf("政治工作", "辅导员"),
            suggestNoticeKeywords("关于开展政治工作、辅导员交流的通知", emptyList()),
        )
        assertEquals(emptyList(), suggestNoticeKeywords("关于开展的通知", listOf("通知")))
    }

    @Test fun undoRestoresOriginalTextAndKeepsLaterChanges() {
        val original = NoticeRule(only = "考试", block = "招聘、ABC")
        val addition = assertNotNull(original.addBlockedWords(NotificationSource.JWC, listOf("abc", "教师", "教师 育人")))
        assertEquals(listOf("教师", "育人"), addition.added)
        assertEquals(original, addition.undo(original.copy(block = addition.updated)))
        val edited = NoticeRule("选课", "${addition.updated}，讲座")
        assertEquals(NoticeRule("选课", "招聘，ABC，讲座"), addition.undo(edited))
    }

    @Test fun undoIgnoresCaseAndKeepsOtherWords() {
        val original = NoticeRule(block = "招聘，σ")
        val addition = assertNotNull(original.addBlockedWords(NotificationSource.JWC, listOf("ABC", "ς")))
        assertEquals(listOf("ABC"), addition.added)

        val restored = addition.undo(NoticeRule(only = "选课", block = "招聘，σ，abc，讲座"))
        assertEquals(NoticeRule(only = "选课", block = "招聘，σ，讲座"), restored)
        assertTrue(restored.accepts("ABC选课安排"))
    }

    @Test fun storeRoundTripsAndDropsClearedRules() {
        val store = NoticeRuleStore(keyValueStore("rules"))
        store.save(mapOf(NotificationSource.JWC to NoticeRule(only = "考试"), NotificationSource.GS to NoticeRule(block = "招生")))
        assertEquals(
            mapOf(NotificationSource.JWC to NoticeRule(only = "考试"), NotificationSource.GS to NoticeRule(block = "招生")),
            NoticeRuleStore(keyValueStore("rules")).load(),
        )

        store.save(mapOf(NotificationSource.JWC to NoticeRule(only = "  ")))
        assertEquals(emptyMap(), NoticeRuleStore(keyValueStore("rules")).load())
    }
}
