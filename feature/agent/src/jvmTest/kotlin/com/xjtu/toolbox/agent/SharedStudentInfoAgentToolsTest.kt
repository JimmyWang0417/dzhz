package com.xjtu.toolbox.agent

import com.xjtu.toolbox.profile.StudentFieldLevel
import com.xjtu.toolbox.profile.StudentInfoDoc
import com.xjtu.toolbox.profile.StudentInfoField
import com.xjtu.toolbox.profile.StudentInfoPart
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SharedStudentInfoAgentToolsTest {

    private val fixturePhone = "13800001234"
    private val fixtureIdCard = "610100200001011234"
    private val fixtureFamilyName = "TestRelative"

    private val sampleDoc = StudentInfoDoc(
        parts = listOf(
            StudentInfoPart(
                title = "\u57FA\u672C\u4FE1\u606F",
                restricted = false,
                rows = listOf(
                    listOf(
                        StudentInfoField("\u59D3\u540D", "XM", "Alice", StudentFieldLevel.PUBLIC),
                        StudentInfoField("\u8F85\u5BFC\u5458\u59D3\u540D", "FDYXM", "AdvisorBob", StudentFieldLevel.PUBLIC),
                        StudentInfoField("\u5B66\u9662", "XY", "CS School", StudentFieldLevel.PUBLIC),
                        StudentInfoField("\u624B\u673A\u53F7", "SJH", fixturePhone, StudentFieldLevel.PERSONAL),
                        // Deliberately mis-tagged as PUBLIC to verify defense-in-depth escalation.
                        StudentInfoField("\u8EAB\u4EFD\u8BC1\u53F7", "SFZH", fixtureIdCard, StudentFieldLevel.PUBLIC),
                    ),
                ),
            ),
            StudentInfoPart(
                title = "\u5BB6\u5EAD\u6210\u5458",
                restricted = true,
                rows = listOf(
                    listOf(
                        StudentInfoField("\u4EB2\u5C5E\u59D3\u540D", "QSXM", fixtureFamilyName, StudentFieldLevel.PUBLIC),
                    ),
                ),
            ),
        ),
    )

    @Test
    fun publicFieldsReturnWithoutConfirmationAndPreferExactMatch() = runTest {
        var confirmCalled = false
        val tool = SharedStudentInfoAgentTools(
            fetch = { sampleDoc },
            confirm = { confirmCalled = true; false },
        )
        val out = tool.execute(
            SharedStudentInfoAgentTools.TOOL,
            """{"fields":["\u59D3\u540D","\u5B66\u9662"]}""",
        )
        assertFalse(confirmCalled)
        assertTrue(out.contains("Alice"))
        assertTrue(out.contains("CS School"))
        assertFalse(out.contains("AdvisorBob"))
    }

    @Test
    fun personalFieldRequiresPerRequestConfirmationAndDeclineDoesNotLeak() = runTest {
        var promptedFields: List<String> = emptyList()
        val declined = SharedStudentInfoAgentTools(
            fetch = { sampleDoc },
            confirm = { fields -> promptedFields = fields; false },
        )
        val declinedOut = declined.execute(
            SharedStudentInfoAgentTools.TOOL,
            """{"fields":["\u624B\u673A\u53F7"]}""",
        )
        assertEquals(listOf("\u624B\u673A\u53F7"), promptedFields)
        assertTrue(declinedOut.contains("user_declined: true"))
        assertFalse(declinedOut.contains(fixturePhone))

        val approved = SharedStudentInfoAgentTools(
            fetch = { sampleDoc },
            confirm = { true },
        )
        val approvedOut = approved.execute(
            SharedStudentInfoAgentTools.TOOL,
            """{"fields":["\u624B\u673A\u53F7"]}""",
        )
        assertTrue(approvedOut.contains(fixturePhone))
        val masked = StudentInfoMasking.mask("phone=$fixturePhone")
        assertFalse(masked.contains(fixturePhone))
    }

    @Test
    fun sensitiveRestrictedAndUnknownFieldsAreNeverReturned() = runTest {
        val tool = SharedStudentInfoAgentTools(
            fetch = { sampleDoc },
            confirm = { true },
        )
        val out = tool.execute(
            SharedStudentInfoAgentTools.TOOL,
            """{"fields":["\u8EAB\u4EFD\u8BC1\u53F7","\u4EB2\u5C5E\u59D3\u540D","\u672A\u77E5\u680F\u76EE"]}""",
        )
        assertFalse(out.contains(fixtureIdCard))
        assertFalse(out.contains(fixtureFamilyName))
        assertTrue(out.contains("sensitive:"))
        assertTrue(out.contains("\u8EAB\u4EFD\u8BC1\u53F7"))
        assertTrue(out.contains("\u4EB2\u5C5E\u59D3\u540D"))
        assertTrue(out.contains("\u672A\u77E5\u680F\u76EE"))
    }

    @Test
    fun handlesInvalidArgsAndUnavailableDoc() = runTest {
        val unavailable = SharedStudentInfoAgentTools(fetch = { null }, confirm = { true })
        assertTrue(unavailable.execute("other_tool", """{"fields":["\u5B66\u9662"]}""").contains("not_found"))
        assertTrue(unavailable.execute(SharedStudentInfoAgentTools.TOOL, """{"fields":[]}""").contains("missing"))
        assertTrue(unavailable.execute(SharedStudentInfoAgentTools.TOOL, """{"fields":["\u5B66\u9662"]}""").contains("profile_unavailable"))
        assertEquals("ss_profile", unavailable.rateLimitKeyOf(SharedStudentInfoAgentTools.TOOL))
        assertEquals(null, unavailable.rateLimitKeyOf("other_tool"))
    }
}
