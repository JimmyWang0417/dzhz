package com.xjtu.toolbox.degree

import com.xjtu.toolbox.auth.StaleSessionOperation
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class DegreeAgentToolsTest {
    private class Fixture : DegreeSource {
        val calls = mutableListOf<String>()
        var afterFetch: () -> Unit = {}
        var afterSearch: () -> Unit = {}
        private val raw = DegreeRaw(
            planCode = "own", planName = "原方案", required = 120.0, notes = "",
            groups = emptyList(), courses = emptyList(), report = null, grades = emptyList(), grade = "2024",
        )

        override suspend fun fetch(): DegreeRaw {
            calls += "fetch"
            afterFetch()
            return raw
        }

        override suspend fun recalculate(): Boolean = fail("工具不得请求教务重算")

        override suspend fun searchPlans(keyword: String, grade: String): DegreePlanPage {
            calls += "search:$keyword:$grade"
            afterSearch()
            return DegreePlanPage(listOf(DegreePlanSummary("other", "目标方案", "学院", grade)), 1)
        }

        override suspend fun fetchPlan(plan: DegreePlanSummary): DegreeRaw {
            calls += "plan:${plan.code}"
            return raw.copy(planCode = plan.code, planName = plan.name)
        }
    }

    @Test
    fun ownPlanOnlyReadsBoundConfirmations() = runTest {
        val fixture = Fixture()
        val tools = DegreeAgentTools(fixture, confirmations = {
            fixture.calls += "confirmed"
            emptyMap()
        })
        assertContains(tools.execute("get_degree_progress", """{"recalculate":true}"""), "原方案")
        assertEquals(listOf("fetch", "confirmed"), fixture.calls)
    }

    @Test
    fun comparingPlansDoesNotLoadPersonalOverridesOrRecalculate() = runTest {
        val fixture = Fixture()
        val tools = DegreeAgentTools(fixture, confirmations = { fail("不能用于其他方案") })
        assertContains(tools.execute("get_degree_progress", """{"plan":"目标"}"""), "目标方案")
        assertEquals(listOf("fetch", "search:目标:2024", "plan:other"), fixture.calls)
    }

    @Test
    fun staleOwnerStopsBeforeLocalOverridesAndFurtherRequests() = runTest {
        var active = true
        val fixture = Fixture()
        val tools = DegreeAgentTools(fixture, current = { active }, confirmations = { fail("已切号") })
        fixture.afterFetch = { active = false }
        assertFailsWith<StaleSessionOperation> { tools.execute("get_degree_progress", "{}") }
        active = true
        fixture.afterSearch = { active = false }
        assertFailsWith<StaleSessionOperation> {
            tools.execute("get_degree_progress", """{"plan":"目标","grade":"2023"}""")
        }
        assertEquals(listOf("fetch", "search:目标:2023"), fixture.calls)
    }

    @Test
    fun errorsDoNotReturnTransportDetails() = runTest {
        val fixture = Fixture().apply { afterFetch = { error("private transport diagnostics") } }
        assertFalse("private" in DegreeAgentTools(fixture).execute("get_degree_progress", "{}"))
        // 写给用户看的原因照说，不然小岱只会怪网络
        fixture.afterFetch = { error("到网页版教务首页把身份切换成「学生」后再试") }
        assertTrue("切换成「学生」" in DegreeAgentTools(fixture).execute("get_degree_progress", "{}"))
    }
}
