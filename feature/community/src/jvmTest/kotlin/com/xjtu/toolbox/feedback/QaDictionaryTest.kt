package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.home.SearchWords
import com.xjtu.toolbox.home.foldWidth
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QaDictionaryTest {
    @Test fun embeddedDictionaryMatchesSourceAndUsesValidTerms() {
        val sources = File("dictionary").listFiles()!!.filter { it.extension == "json" }
        val expected = sources.associate { it.nameWithoutExtension to Json.parseToJsonElement(it.readText()) }
        assertEquals(expected, Json.parseToJsonElement(QA_DICTIONARY_JSON).jsonObject.toMap())
        val data = lexicon
        val seen = mutableSetOf<String>()
        fun checkTerm(term: String) {
            assertTrue(term.isNotBlank() && term == term.trim().foldWidth(), "词条为空或未规范化：$term")
        }
        for (group in SearchWords.synonyms) {
            assertTrue(group.size >= 2, "同义词组至少包含两个词：$group")
            assertTrue(group.first().matches(Regex("[一-鿿]+|[a-z0-9]+")), "首词应为纯中文或字母数字：$group")
            for (term in group) {
                checkTerm(term)
                assertTrue(seen.add(term), "问答同义词重复：$term")
                assertEquals(group, queryParts(term, drafting = false).single(), term)
            }
        }
        data.expandWhenAlone.forEach { (word, targets) ->
            checkTerm(word)
            assertTrue(targets.isNotEmpty() && targets.all { it.isNotBlank() }, word)
            val parts = queryParts(word, drafting = false).single()
            assertTrue(parts.containsAll(targets), word)
        }
        (data.filters.draftOnly + SearchWords.genericWords).forEach(::checkTerm)
    }

    @Test fun serviceKeywordsReachTheirServiceInSearch() {
        val titles = AppServices.all.map { it.title }.toSet()
        for ((title, keywords) in SearchWords.serviceKeywords) {
            assertTrue(title in titles, title)
            val item = FeedbackPublicQa(title, "")
            for (word in keywords) {
                assertTrue(isServiceTerm(word.foldWidth()), word)
                assertEquals(item, searchQa(word, listOf(item)).singleOrNull()?.qa, word)
            }
        }
    }

    @Test fun phrasesSurviveFilteringAndMatchEveryTarget() {
        for ((phrase, targets) in lexicon.phrases) {
            assertTrue(phrase.isNotBlank() && targets.isNotEmpty())
            for (target in targets) {
                assertTrue(target.isNotBlank())
                val item = FeedbackPublicQa(target, "")
                for (draft in listOf(true, false)) {
                    assertEquals(item, searchQa(phrase, listOf(item), draft).singleOrNull()?.qa, phrase)
                }
            }
        }
    }

    @Test fun configurationHasValidBounds() {
        with(lexicon.tokenization) {
            assertTrue(fragmentSize > 0 && minDraftLatinLength > 0 && maxFragments > 0)
            assertTrue(minPinyinLength > 0 && minPinyinAliasLength in minPinyinLength..maxPinyinLength)
        }
        with(lexicon.ranking) {
            assertTrue(titleWeight >= answerWeight && answerWeight > 0)
            assertTrue(searchCoverage in 0.0..1.0 && draftCoverage in searchCoverage..1.0)
            assertTrue(maxDraftThreshold > 0 && suggestionLimit > 0)
        }
    }

    @Test fun layersDoNotTurnRelatedSearchTermsIntoDraftDuplicates() {
        checkSearchCases("layers")
        assertTrue(dictionaryCases.queryParts.isNotEmpty())
        for (case in dictionaryCases.queryParts) {
            assertEquals(case.expected, queryParts(case.query, drafting = case.drafting), case.query)
        }
    }
}
