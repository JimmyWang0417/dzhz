package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.degree.*
import com.xjtu.toolbox.demo.DemoBusSource
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class MobileAgentModulesTest {
    @Test fun absentDegreeSourceLeavesPublicBusAndNamedCampusMapAvailable() = runTest {
        val public = CompositeAgentTools(AgentTools.None, mobileAgentModules(DemoBusSource, null, "", { false }))
        assertContains(public.toolDefinitions, "get_campus_bus")
        assertFalse("get_degree_progress" in public.toolDefinitions)
        assertContains(public.toolDefinitions, "campus_map")
        assertContains(public.toolDefinitions, """"required":["from"]""")
        assertFalse("my_location" in public.toolDefinitions)
        assertEquals(ToolReply.missing("from"), public.execute("campus_map", "{}"))
        val route = public.execute("campus_map", """{"from":"主楼A-403","to":"钱学森图书馆"}""")
        assertContains(route, "步行约")
        val map = assertIs<CampusMapWidget>(public.drainWidgets().single())
        assertTrue(map.route)
        assertNull(map.here)
    }

    @Test fun onlyAnExplicitHostProviderEnablesLocationAndIsCalledOnDemand() = runTest {
        var calls = 0
        val modules = mobileAgentModules(DemoBusSource, null, "", { true }, locate = { calls++; null })
        val all = CompositeAgentTools(AgentTools.None, modules)
        all.execute("campus_map", """{"from":"主楼A-403"}""")
        assertEquals(0, calls)
        all.execute("my_location", "{}")
        assertEquals(1, calls)
    }

    @Test fun replacementAccountCannotUseAnExistingTool() = runTest {
        val source = object : DegreeSource {
            override suspend fun fetch(): DegreeRaw = fail("stale read")
            override suspend fun recalculate(): Boolean = fail("unexpected write")
            override suspend fun searchPlans(keyword: String, grade: String): DegreePlanPage = fail("stale search")
            override suspend fun fetchPlan(plan: DegreePlanSummary): DegreeRaw = fail("stale plan")
        }
        var current = true
        val all = CompositeAgentTools(AgentTools.None, mobileAgentModules(DemoBusSource, source, "fixture", { current }))
        assertContains(all.toolDefinitions, "get_campus_bus")
        assertContains(all.toolDefinitions, "get_degree_progress")
        current = false
        assertFailsWith<StaleSessionOperation> { all.execute("get_degree_progress", "{}") }
    }
}
