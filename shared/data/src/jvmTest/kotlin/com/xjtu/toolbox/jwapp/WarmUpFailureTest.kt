package com.xjtu.toolbox.jwapp

import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.degree.AppDegreeSourceCore
import com.xjtu.toolbox.degree.DegreeJwxtRequest
import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** 预热、查身份这类前置请求失败，不能连累后面本来查得到的数据。 */
class WarmUpFailureTest {
    @Test
    fun `精确成绩的预热页打不开时照常查成绩`() = runTest {
        val core = CjcxApiCore { url, _, _ ->
            if (url == JwxtEndpoint.SCORES_INDEX.url) throw IOException("timeout")
            """{"code":"0","datas":{"xscjcx":{"totalSize":1,"rows":[{"KCM":"高数","XNXQDM":"2025-2026-1","ZCJ":90,"XFJD":4.0,"XF":5}]}}}"""
        }
        assertEquals(listOf("高数"), core.getAllScores().map { it.courseName })
    }

    @Test
    fun `查不到当前身份时照常搜索培养方案`() = runTest {
        for (reply in listOf<String?>(null, "<html>502</html>", """{"datas":null}""")) {
            val source = AppDegreeSourceCore(
                request = DegreeJwxtRequest { url, _, _ ->
                    when (url) {
                        JwxtEndpoint.CURRENT_USER.url -> reply ?: throw IOException("timeout")
                        JwxtEndpoint.CATALOG.url -> """{"code":"0","datas":{"qxpyfacxzl":{"totalSize":0,"rows":[]}}}"""
                        else -> ""
                    }
                },
                grades = { emptyList() },
            )
            assertEquals(0, source.searchPlans("", "").plans.size)
        }
    }
}
