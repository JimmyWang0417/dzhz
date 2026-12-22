package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.fitness.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class FitnessAgentQueryTest {
    private class Fixture : FitnessSource {
        var active = true
        var afterYears: () -> Unit = {}
        var afterScore: () -> Unit = {}
        val calls = mutableListOf<String>()

        override suspend fun years(): List<FitnessYear> {
            calls.add("years")
            afterYears()
            return listOf(
                FitnessYear("next", "9998-9999", true),
                FitnessYear("older", "2020-2021", false),
                FitnessYear("recent", "2021-2022", false),
            )
        }

        override suspend fun score(yearNum: String): FitnessScore {
            calls.add(yearNum)
            afterScore()
            return FitnessScore(
                "mock-id", "测试同学", "85", "良好", "mock-type", "已完成", "mock-sex", "mock-grade",
                listOf(FitnessItem("50 米", "7.5", "良好", ""), FitnessItem("跳远", "--", "", "")),
            )
        }

        suspend fun read(year: String? = null, includeIdentity: Boolean = false) =
            fitnessAgentQuery(this, year, { active }, includeIdentity)
    }

    @Test fun previewSkipsFutureYearAndOmitsIdentifyingFields() = runTest {
        val source = Fixture()
        assertEquals("体测成绩（2021-2022）\n总分：85，等级：良好\n状态：已完成\n• 50 米: 7.5（良好）\n• 跳远: --",
            source.read())
        assertEquals(listOf("years", "recent"), source.calls)
    }

    @Test fun requestedYearUsesServerKeyAndOriginalFormatIsPreserved() = runTest {
        val source = Fixture()
        assertEquals("体测成绩（2020-2021）：测试同学 mock-id\n总分：85，等级：良好\n状态：已完成\n• 50 米: 7.5（良好）\n• 跳远: --",
            source.read("2020 至 2021", includeIdentity = true))
        assertEquals(listOf("years", "older"), source.calls)
    }

    @Test fun unknownYearListsEligibleOptionsWithoutFetchingAScore() = runTest {
        val source = Fixture()
        assertEquals(ToolReply.notFound("year", "2019", listOf("2021", "2020")), source.read("2019"))
        assertEquals(listOf("years"), source.calls)
    }

    @Test fun accountSwitchBlocksSecondRequestAndRejectsLateScore() = runTest {
        val first = Fixture()
        first.afterYears = { first.active = false }
        assertFailsWith<StaleSessionOperation> { first.read() }
        assertEquals(listOf("years"), first.calls)
        val second = Fixture()
        second.afterScore = { second.active = false }
        assertFailsWith<StaleSessionOperation> { second.read() }
    }

    @Test fun cancellationAndExpiredSessionPropagateButServerMessageIsPrivate() = runTest {
        val source = Fixture()
        source.afterScore = { throw CancellationException() }
        assertFailsWith<CancellationException> { source.read() }
        source.afterScore = { throw Expired() }
        assertFailsWith<Expired> { source.read() }
        source.afterScore = { error("private URL") }
        assertEquals(ToolReply.failed("get_fitness_score", "request_failed"), source.read())
    }

    private class Expired : Exception(), SessionExpiredFailure
}
