package com.xjtu.toolbox.feedback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QaSearchTest {
    @Test fun aliasesAndFragmentsHighlightTheMatchedText() = checkSearchCases("fragments")

    @Test fun pinyinMatchesTitlesAndFindsTheDisplaySpan() = checkSearchCases("pinyin")

    @Test fun draftIgnoresPolitePhrasesAndRanksTitlesAboveAnswers() = checkSearchCases("draft")

    @Test fun oneOfThreeTitleHitsOnlyQualifiesForSearch() = checkSearchCases("coverage")

    @Test fun blankSearchAndTiesKeepServerOrderAndOnlyThreeSuggestions() = checkSearchCases("ties")

    @Test fun commonCampusQueriesRankTheRelevantPublicItemFirst() = checkSearchCases("campus")

    @Test fun gradesAndAssistantExpandWithoutTreatingGameScoresAsGpa() = checkSearchCases("grades")

    @Test fun contextAndAsciiWordBoundariesPreventFalseDuplicates() = checkSearchCases("boundaries")

    @Test fun verboseReportsKeepTheSymptomButPoliteBoilerplateAloneIsSilent() = checkSearchCases("polite")

    @Test fun exactPhraseWinsTiesAndInitialsHighlightTheOriginalTitle() = checkSearchCases("exact")

    @Test fun serviceAliasesWorkInBothDirectionsAndHighlightOriginalText() {
        val pairs = dictionaryCases.aliasPairs.map { pair ->
            assertEquals(2, pair.size, pair.toString())
            pair[0] to pair[1]
        }
        assertTrue(pairs.isNotEmpty())
        for ((query, title) in pairs + pairs.map { it.second to it.first }) {
            val qa = FeedbackPublicQa(title, "")
            for (drafting in listOf(true, false)) {
                val hit = searchQa(query, listOf(qa), drafting).single()
                assertTrue(title.indices in qaHighlights(title, hit.terms, pinyin = true), query)
            }
        }
    }

    @Test fun keywordsInMiddleOfLongReportSurviveAndGenericAssociationsStaySeparate() = checkSearchCases("long")

    @Test fun everyBuiltInServiceAliasAndFeatureIsSearchableInQuestionsAndAnswers() {
        for (service in com.xjtu.toolbox.home.AppServices.all) {
            val names = service.aliases + service.features.map { it.substringBefore('：') } + service.title
            for (name in names) {
                val question = FeedbackPublicQa(name, "")
                val answer = FeedbackPublicQa("", name)
                val hits = searchQa(name, listOf(answer, question))
                assertEquals(listOf(question, answer), hits.map { it.qa }, name)
                assertTrue(name.indices in qaHighlights(name, hits.first().terms, true), name)
                if (name == service.title) assertEquals(question, searchQa(name, listOf(question), drafting = true).single().qa)
            }
        }
    }

    @Test fun relatedServiceFollowsLiteralResultsAndNeverTriggersDraftSuggestions() = checkSearchCases("related")
}
