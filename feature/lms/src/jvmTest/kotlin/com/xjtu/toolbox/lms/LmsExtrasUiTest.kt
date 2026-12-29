package com.xjtu.toolbox.lms

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.io.File
import javax.swing.SwingUtilities
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 附加功能只从顶栏菜单进，一张半屏页只放一个功能，关掉回到原来那一页。 */
@OptIn(ExperimentalComposeUiApi::class)
class LmsExtrasUiTest {
    private val courseExtraTitles = listOf("课堂签到", "课堂互动", "学习统计", "AI 助手", "知识图谱", "我的错题本")

    @Test
    fun coursePageOpensEachExtraAloneAndReturns() = screen(initialCourseId = 1) {
        // 从日程等入口带课程 id 直达，落在课程页
        assertShown("第一章课件")
        courseExtraTitles.forEach { assertHidden(it) }
        assertTrue(source.requests.isEmpty(), "没打开功能就请求了 ${source.requests}")

        val expected = listOf(
            Triple("课堂签到", listOf("暂无进行中的签到", "第三周点名 · 已签到"), setOf("currentRollcalls", "rollcalls")),
            Triple("课堂互动", listOf("随堂投票"), setOf("ongoingInteractions", "interactions", "classroomQuizzes")),
            Triple("学习统计", listOf("个人完成度", "82%", "90%", "78%"), setOf("studentStats", "myCompleteness")),
            Triple("AI 助手", listOf("智能问答、章节摘要", "本课助手可以回答课程问题"), setOf("aiCapabilities", "assistant")),
            Triple("知识图谱", listOf("向量空间"), setOf("nodes")),
            Triple("我的错题本", listOf("第 2 题"), setOf("corrections")),
        )
        for ((title, contents, requests) in expected) {
            source.requests.clear()
            openExtra(title)
            assertShown(title)
            contents.forEach { assertShown(it) }
            (courseExtraTitles - title).forEach { assertHidden(it) }
            assertEquals(requests, source.requests.toSet(), "$title 只该请求自己的数据")
            screenshot("course-$title")
            back()
            assertHidden(title)
            assertShown("第一章课件")
        }
    }

    @Test
    fun wideCoursePageAndTappingOutsideCloses() = screen(initialCourseId = 1, width = 1200) {
        click("更多功能")
        courseExtraTitles.forEach { assertShown(it) }
        screenshot("wide-menu")
        click("学习统计")
        assertShown("82%")
        screenshot("wide-sheet")
        tap(600f, 60f)
        assertHidden("学习统计")
        assertShown("第一章课件")
    }

    @Test
    fun failedAndEmptyResultsKeepTheirOwnStates() = screen(initialCourseId = 1) {
        source.failing += listOf("rollcalls", "corrections")
        source.empty += "nodes"

        openExtra("课堂签到")
        assertShown("暂无进行中的签到")
        assertShown("暂时无法读取，请刷新重试。")
        source.failing.clear()
        click("刷新")
        assertShown("第三周点名 · 已签到")
        back()

        openExtra("知识图谱")
        assertShown("暂无知识点")
        back()

        source.failing += "corrections"
        openExtra("我的错题本")
        assertShown("加载失败")
        source.failing.clear()
        click("重试")
        assertShown("第 2 题")
    }

    @Test
    fun failedRollcallAndEmptyInteractionsStayInTheCourse() = screen(initialCourseId = 1) {
        source.failing += "currentRollcalls"
        source.empty += listOf("rollcalls", "interactions", "classroomQuizzes")
        openExtra("课堂签到")
        assertShown("暂时无法读取，请刷新重试。")
        assertHidden("暂无进行中的签到")
        assertShown("我的签到记录")
        assertShown("暂无记录")
        assertTrue(canClick("打开网页版"))
        assertTrue(openedUrls.isEmpty())
        assertFalse(hasLabel("请在思源学堂选择本课程，亲自完成签到或作答。"))

        source.failing.clear()
        source.pending = listOf(LmsClassroomItem("数字签到", numberRollcall = LmsNumberRollcall(1, 9, 7)))
        click("刷新")
        assertHidden("暂时无法读取，请刷新重试。")
        assertShown("4 位签到码")
        assertFalse("answer" in source.requests)
        back()

        openExtra("课堂互动")
        assertShown("暂无进行中的互动")
        assertShown("本课互动")
        assertShown("暂无记录")
        assertHidden("暂时无法读取，请刷新重试。")
        assertTrue(canClick("打开网页版"))
        assertTrue(openedUrls.isEmpty())
        assertFalse(hasLabel("请在思源学堂选择本课程，亲自完成签到或作答。"))
        source.empty.remove("interactions")
        click("刷新")
        assertShown("随堂投票")
        assertTrue(openedUrls.isEmpty())
    }

    @Test
    fun classroomWebFallbackOnlyOpensTheCurrentCourseOnRequest() = screen(initialCourseId = 2) {
        source.failing += "currentRollcalls"
        source.empty += listOf("rollcalls", "interactions", "classroomQuizzes")
        for ((index, title) in listOf("课堂签到", "课堂互动").withIndex()) {
            openExtra(title)
            assertEquals(index, openedUrls.size)
            click("打开网页版")
            assertEquals(List(index + 1) { "$LMS_SITE_URL/course/2" }, openedUrls)
            assertHidden(title)
            assertFalse("answer" in source.requests)
        }
    }

    @Test
    fun classroomWithoutWebHostOnlyShowsNativeActions() = screen(initialCourseId = 1, withWeb = false) {
        for (title in listOf("课堂签到", "课堂互动")) {
            openExtra(title)
            assertTrue(canClick("刷新"))
            assertFalse(hasLabel("打开网页版"))
            back()
        }
    }

    @Test
    fun emptyCourseStillReachesExtras() = screen(initialCourseId = 2) {
        assertShown("暂无活动或公告")
        openExtra("课堂互动")
        assertShown("随堂投票")
    }

    @Test
    fun batchSelectionDisablesTheMenu() = screen(initialCourseId = 1) {
        assertTrue(canClick("更多功能"))
        click("批量下载")
        assertShown("已选 0")
        assertFalse(canClick("更多功能"))
        click("退出批量下载")
        openExtra("学习统计")
        assertShown("82%")
    }

    @Test
    fun openingTheSchoolSiteClosesTheSheet() = screen(initialCourseId = 1) {
        openExtra("AI 助手")
        click("在学堂打开本课程")
        assertEquals(listOf("$LMS_SITE_URL/course/1"), openedUrls)
        assertHidden("AI 助手")
    }

    @Test
    fun recentCoursesOpenFromTheListMenu() = screen {
        assertShown("学堂消息与公告")
        assertShown("3 条未读")
        assertHidden("最近访问的课程")
        screenshot("list")
        openExtra("最近访问的课程")
        assertTrue("recentCourses" in source.requests)
        click("往年课程")
        assertHidden("最近访问的课程")
        assertShown("暂无活动或公告")
    }

    @Test
    fun videoRecordsOpenFromTheActivityMenu() = screen(initialCourseId = 1, initialActivityId = 12) {
        assertHidden("课件小测")
        assertHidden("未看片段")
        openExtra("未看片段")
        assertShown("1:05 – 2:10")
        assertHidden("课件小测")
        back()
        openExtra("课件小测")
        assertShown("0:30 · 小测 1")
        click("我的提交")
        assertShown("得分 5.0")
        assertHidden("未看片段")
        click("查看课件与小测")
        assertShown("$LMS_H5_BASE_URL/course/1/online-video/12/info")
        assertTrue(openedUrls.isEmpty())
    }

    @Test
    fun materialQuizMatchesTheAttachmentAndRetriesOnlyTheSubmission() = screen(initialCourseId = 1, initialActivityId = 13) {
        assertTrue(source.requests.isEmpty())
        openExtra("课件小测")
        assertShown("例题.pdf")
        assertShown("3 题 · 已提交 2 次")
        assertShown("1 题 · 未提交")
        assertEquals(listOf("coursewareQuizzes"), source.requests)
        source.failing += "quizSubmission"
        click("我的提交")
        assertShown("加载失败")
        source.failing.clear()
        click("重试")
        assertShown("得分 5.0")
        assertEquals(listOf("coursewareQuizzes", "quizSubmission", "quizSubmission"), source.requests)
        click("查看课件与小测")
        assertShown("$LMS_H5_BASE_URL/course/1/material/13/info")
        assertTrue(openedUrls.isEmpty())
    }

    @Test
    fun nonVideoActivityAndPlainSourceHaveNoMenu() {
        screen(initialCourseId = 1, initialActivityId = 11) {
            assertShown("第一章课件")
            assertHidden("更多功能")
        }
        screen(initialCourseId = 1, source = FixtureSource(extras = false)) {
            assertShown("第一章课件")
            assertHidden("更多功能")
        }
    }

    @Test
    fun numberRollcallRequiresFourDigitsAndExplicitConfirmation() = screen(initialCourseId = 1) {
        source.pending = listOf(LmsClassroomItem("数字签到", status = "待签到", numberRollcall = LmsNumberRollcall(1, 9, 7)))
        openExtra("课堂签到")
        assertShown("数字签到 · 待签到")
        assertFalse(canClick("确认签到"))
        enterCode("01a3")
        enterCode("12345")
        assertCode("")
        enterCode("123")
        assertFalse(canClick("确认签到"))
        enterCode("0123")
        assertTrue(canClick("确认签到"))
        assertFalse("answer" in source.requests)
        screenshot("number-rollcall")
        click("确认签到", repeatCount = 2)
        assertEquals(1, source.requests.count { it == "answer" })
        assertShown("签到成功")
        assertHidden("确认签到")
        assertEquals(2, source.requests.count { it == "rollcalls" })
    }

    @Test
    fun numberRollcallRemapsSelectionAndComposingRangeAfterPaste() {
        val pasted = TextFieldValue("0 912", TextRange(3), TextRange(1, 3))
        assertEquals(TextFieldValue("0912", TextRange(2), TextRange(1, 2)), normalizeRollcallCode(pasted))
        val reversed = TextFieldValue("0 1 2 3", TextRange(7, 2), TextRange(1, 2))
        assertEquals(TextFieldValue("0123", TextRange(4, 1)), normalizeRollcallCode(reversed))
    }

    @Test
    fun numberRollcallTapsMoveCaretToPopulatedCells() = screen(initialCourseId = 1, width = 340) {
        source.pending = listOf(LmsClassroomItem("数字签到", numberRollcall = LmsNumberRollcall(1, 9, 7)))
        openExtra("课堂签到")
        val bounds = codeField().boundsInRoot
        tap(bounds.center.x, bounds.center.y)
        insertCode("0123")
        for (index in listOf(2, 0, 3, 1)) {
            tap(bounds.left + bounds.width * (index + 0.5f) / 4, bounds.center.y)
            assertEquals(TextRange(index), codeField().config.getOrNull(SemanticsProperties.TextSelectionRange))
        }
        backspace()
        assertCode("123", focused = true)
        insertCode(" 0")
        assertCode("0123", focused = true)
        assertEquals(TextRange(1), codeField().config.getOrNull(SemanticsProperties.TextSelectionRange))
    }

    @Test
    fun numberRollcallEditsOneFieldAndRefocusesAfterWrongCode() = screen(initialCourseId = 1, width = 340) {
        source.pending = listOf(LmsClassroomItem("数字签到", numberRollcall = LmsNumberRollcall(1, 9, 7)))
        source.submissionResult = LmsRollcallResult.WRONG_CODE
        source.expectedCode = "0129"
        openExtra("课堂签到")
        assertShown("4 位签到码")
        val bounds = codeField().boundsInRoot
        tap(bounds.right - 24f, bounds.center.y)
        assertCode("", focused = true)
        insertCode("01 23")
        assertCode("0123", focused = true)
        backspace()
        assertCode("012", focused = true)
        assertFalse(canClick("确认签到"))
        screenshot("number-rollcall-edit")
        insertCode("9")
        assertCode("0129", focused = true)
        assertEquals(ImeAction.Done, codeField().config.getOrNull(SemanticsProperties.ImeAction))
        assertTrue(assertNotNull(codeField().config.getOrNull(SemanticsActions.OnImeAction)?.action).invoke())
        settle()
        assertCode("0129", focused = false)
        assertFalse("answer" in source.requests)
        click("确认签到", repeatCount = 2)
        assertShown("签到码有误，请重新输入。")
        assertEquals("签到码有误，请重新输入。", codeField().config.getOrNull(SemanticsProperties.Error))
        assertCode("", focused = true)
        assertFalse(canClick("确认签到"))
        screenshot("number-rollcall-retry")
        source.submissionResult = LmsRollcallResult.SUCCESS
        source.expectedCode = "0123"
        insertCode("0123")
        assertCode("0123", focused = true)
        assertHidden("签到码有误，请重新输入。")
        assertEquals(1, source.requests.count { it == "answer" })
        click("确认签到", repeatCount = 2)
        assertShown("签到成功")
        assertEquals(2, source.requests.count { it == "answer" })
    }

    @Test
    fun pendingRollcallInHistoryIsAvailableOnceEvenWithOverlappingResults() = screen(initialCourseId = 1) {
        source.history = listOf(LmsClassroomItem("数字签到", status = "待签到", numberRollcall = LmsNumberRollcall(1, 9, 7)))
        openExtra("课堂签到")
        assertShown("确认签到")
        assertHidden("暂无进行中的签到")
        source.pending = source.history
        click("刷新")
        enterCode("1234") // 输入驱动要求页面只有一个输入框
        assertFalse("answer" in source.requests)
        back()
        assertFalse("answer" in source.requests)
    }

    @Test
    fun unknownSubmissionStaysLockedWhenLateRowsPushTheFormOffScreen() = screen(initialCourseId = 1) {
        val gate = CompletableDeferred<Unit>()
        source.waitCurrent = gate
        source.history = listOf(LmsClassroomItem("数字签到", numberRollcall = LmsNumberRollcall(1, 9, 7)))
        source.pending = List(5) { LmsClassroomItem("其他点名 $it") }
        source.submissionResult = LmsRollcallResult.UNKNOWN
        openExtra("课堂签到")
        enterCode("0123")
        click("确认签到")
        assertShown("暂时无法确认签到结果，请先刷新记录。")
        gate.complete(Unit)
        settle()
        assertHidden("确认签到")
        click("显示更多")
        assertTrue(hasLabel("暂时无法确认签到结果，请先刷新记录。"))
        assertFalse(canClick("确认签到"))
        assertEquals(1, source.requests.count { it == "answer" })
        source.pending = emptyList()
        click("刷新")
        enterCode("0123")
        assertTrue(canClick("确认签到"))
    }

    @Test
    fun unclearSubmissionStillRequiresRefreshAfterClosingTheSheet() = screen(initialCourseId = 1) {
        source.pending = listOf(LmsClassroomItem("数字签到", numberRollcall = LmsNumberRollcall(1, 9, 7)))
        source.submissionResult = LmsRollcallResult.UNKNOWN
        openExtra("课堂签到")
        enterCode("0123")
        click("确认签到")
        assertShown("暂时无法确认签到结果，请先刷新记录。")
        back()
        openExtra("课堂互动")
        click("刷新")
        back()
        openExtra("课堂签到")
        assertShown("暂时无法确认签到结果，请先刷新记录。")
        assertFalse(canClick("确认签到"))
        click("刷新")
        enterCode("0123")
        assertTrue(canClick("确认签到"))
        assertEquals(1, source.requests.count { it == "answer" })
    }

    @Test
    fun closingWhileAwaitingReceiptPreservesUnknownOutcome() = screen(initialCourseId = 1) {
        source.pending = listOf(LmsClassroomItem("数字签到", numberRollcall = LmsNumberRollcall(1, 9, 7)))
        val answer = CompletableDeferred<Unit>()
        source.waitAnswer = answer
        openExtra("课堂签到")
        enterCode("0123")
        click("确认签到")
        assertShown("正在签到…")
        assertFalse(canClick("打开网页版"))
        back()
        answer.complete(Unit)
        openExtra("课堂签到")
        assertShown("暂时无法确认签到结果，请先刷新记录。")
        assertFalse(canClick("确认签到"))
        assertEquals(1, source.requests.count { it == "answer" })
        click("刷新")
        enterCode("0123")
        assertTrue(canClick("确认签到"))
    }

    @Test
    fun readOnlyTransportOpensTheSchoolConfirmationWithoutSendingACode() = screen(initialCourseId = 1) {
        source.nativeSubmission = false
        source.pending = listOf(LmsClassroomItem("数字签到", numberRollcall = LmsNumberRollcall(1, 9, 7)))
        openExtra("课堂签到")
        assertHidden("确认签到")
        assertTrue(openedUrls.isEmpty())
        click("输入签到码")
        assertShown("$LMS_H5_BASE_URL/course/1/number-rollcall/9/answer")
        assertTrue(openedUrls.isEmpty())
        source.pending = emptyList()
        back()
        assertShown("暂无进行中的签到")
        assertEquals(2, source.requests.count { it == "currentRollcalls" })
        assertFalse("answer" in source.requests)
    }

    @Test
    fun classroomExamDoesNotOpenTheVideoWithTheSameId() = screen(initialCourseId = 1) {
        openExtra("课堂互动")
        assertShown("课堂练习")
        assertFalse("classroomQuizDetail" in source.requests)
        click("测试详情")
        assertShown("进行中 · 3 题 · 限时 5 分钟")
        assertFalse("classroomQuizResult" in source.requests)
        click("我的测试结果")
        assertShown("已作答 2 题")
        screenshot("quiz")
        click("进入随堂测试")
        assertShown("$LMS_H5_BASE_URL/course/1/quiz/12/info")
        assertTrue(openedUrls.isEmpty())
    }

    @Test
    fun interactionProgressReloadsAfterLeavingTheEmbeddedPlayer() = screen(initialCourseId = 1, initialActivityId = 14) {
        assertShown("播放并作答")
        assertShown("已完成 · 已作答 3/3 题")
        assertShown("00:02:15")
        assertShown("已答 2/2")
        assertEquals(1, source.requests.count { it == "interactionSubmission" })
        assertShown("得分 5.0")
        screenshot("interaction")
        click("作答明细")
        assertShown("我的选择 · 是")
        click("播放并作答")
        assertShown("$LMS_H5_BASE_URL/course/1/interactive-material/14/info")
        assertTrue(openedUrls.isEmpty())
        back()
        assertShown("已完成 · 已作答 3/3 题")
        assertEquals(2, source.requests.count { it == "interactionSubmission" })
    }

    @Test
    fun homeworkSubmissionUpdatesCourseAfterLeavingDetail() {
        val homework = LmsActivity(21, 1, LmsActivityType.HOMEWORK, title = "矩阵作业")
        screen(initialCourseId = 1, source = FixtureSource(homework = homework)) {
            assertShown("待交 · 1 项")
            click(homework.title)
            click("去提交作业")
            assertEquals(1, openedUrls.size)
            source.visible.value = false
            settle()
            val result = CompletableDeferred<LmsActivity>()
            source.homeworkResult = result
            source.visible.value = true
            settle()
            back()
            assertShown("待交 · 1 项")
            result.complete(homework.copy(submissionList = LmsSubmissionListResponse(listOf(
                LmsSubmissionItem(id = 101, activityId = 21, status = "submitted"),
            ))))
            settle()
            assertHidden("待交 · 1 项")
            assertShown("已交 · 1 项")
            assertShown("已提交")
            click(homework.title)
            assertShown("再交一次（学堂网页）")
        }
    }

    // ── 驱动 ──

    private fun screen(
        initialCourseId: Int? = null,
        initialActivityId: Int? = null,
        width: Int = 390,
        source: FixtureSource = FixtureSource(),
        withWeb: Boolean = true,
        block: Driver.() -> Unit,
    ) = SwingUtilities.invokeAndWait {
        val openedUrls = mutableListOf<String>()
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val backInput = DirectNavigationEventInput()
        val backOwner = object : NavigationEventDispatcherOwner {
            override val navigationEventDispatcher = NavigationEventDispatcher().apply { addInput(backInput) }
        }
        val visible = io.github.dzhz.ui.page.PageSignal { source.visible.value }
        val scene = ImageComposeScene(width, 820, Density(1f)) {
            CompositionLocalProvider(
                androidx.lifecycle.compose.LocalLifecycleOwner provides owner,
                LocalNavigationEventDispatcherOwner provides backOwner,
                io.github.dzhz.ui.page.LocalPageVisible provides visible,
            ) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    LmsScreen(
                        source = source,
                        onBack = { error("不该退出思源学堂") },
                        initialCourseId = initialCourseId,
                        initialActivityId = initialActivityId,
                        onOpenUrl = if (withWeb) { url -> openedUrls += url } else null,
                        classroomPlayer = { task, _ -> io.github.dzhz.ui.controls.Text(task.url) },
                    )
                }
            }
        }
        try {
            Driver(scene, source, openedUrls, backInput).apply { settle() }.block()
        } finally {
            scene.close()
        }
    }

    private class Driver(
        val scene: ImageComposeScene,
        val source: FixtureSource,
        val openedUrls: List<String>,
        private val backInput: DirectNavigationEventInput,
    ) {
        private var time = 0L

        fun settle() = repeat(90) {
            time += 16_000_000L
            scene.render(time)
        }

        private fun nodes() = scene.semanticsOwners.flatMap { descendants(it.rootSemanticsNode) }
        private fun shown(label: String) = nodes().any { label in it.labels() && it.boundsInRoot.height > 0f }

        fun hasLabel(label: String) = nodes().any { label in it.labels() }
        fun assertShown(label: String) = assertTrue(shown(label), "没有显示「$label」，现有 ${nodes().flatMap { it.labels() }}")
        fun assertHidden(label: String) = assertFalse(shown(label), "不该显示「$label」")

        /** 禁用的按钮仍带点击语义，另有 Disabled 标记。 */
        fun canClick(label: String) = nodes().any {
            label in subtreeLabels(it) && it.config.getOrNull(SemanticsActions.OnClick) != null &&
                it.config.getOrNull(SemanticsProperties.Disabled) == null
        }

        fun codeField() = nodes().single { it.config.getOrNull(SemanticsActions.SetText) != null }

        fun assertCode(code: String, focused: Boolean? = null) {
            val field = codeField().config
            assertEquals(code, field.getOrNull(SemanticsProperties.EditableText)?.text)
            if (focused != null) assertEquals(focused, field.getOrNull(SemanticsProperties.Focused))
        }

        fun enterCode(code: String) {
            val setText = assertNotNull(codeField().config.getOrNull(SemanticsActions.SetText)?.action)
            assertTrue(setText(AnnotatedString(code)))
            settle()
        }

        fun insertCode(code: String) {
            val insert = assertNotNull(codeField().config.getOrNull(SemanticsActions.InsertTextAtCursor)?.action)
            assertTrue(insert(AnnotatedString(code)))
            settle()
        }

        @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
        fun backspace() {
            scene.sendKeyEvent(KeyEvent(Key.Backspace, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Backspace, KeyEventType.KeyUp))
            settle()
        }

        fun click(label: String, repeatCount: Int = 1) {
            val action = nodes().filter { label in subtreeLabels(it) }
                .mapNotNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }.lastOrNull()
            repeat(repeatCount) { assertTrue(assertNotNull(action, "找不到可点击的「$label」").invoke()) }
            settle()
        }

        fun openExtra(title: String) {
            click("更多功能")
            click(title)
        }

        fun back() {
            backInput.backCompleted()
            settle()
        }

        fun tap(x: Float, y: Float) {
            scene.sendPointerEvent(PointerEventType.Press, Offset(x, y))
            scene.sendPointerEvent(PointerEventType.Release, Offset(x, y))
            settle()
        }

        fun screenshot(name: String) {
            val file = File("build/reports/layout/lms-extras-$name.png")
            file.parentFile.mkdirs()
            file.writeBytes(assertNotNull(scene.render(time).encodeToData()).bytes)
        }

        private fun descendants(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::descendants)
        private fun subtreeLabels(node: SemanticsNode) = descendants(node).flatMap { it.labels() }
        private fun SemanticsNode.labels() =
            config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }

    /** 只记附加功能的请求。课程 2 没有任何内容。 */
    private class FixtureSource(private val extras: Boolean = true, homework: LmsActivity? = null) : LmsSource {
        val visible = androidx.compose.runtime.mutableStateOf(true)
        var homeworkResult: CompletableDeferred<LmsActivity>? = null
        val requests = mutableListOf<String>()
        val failing = mutableSetOf<String>()
        val empty = mutableSetOf<String>()

        private fun <T> reply(name: String, value: T): T {
            requests += name
            if (name in failing) error("fixture")
            return value
        }
        private fun <T> replyList(name: String, vararg values: T): List<T> =
            reply(name, if (name in empty) emptyList() else values.toList())

        private val activities = if (homework != null) listOf(homework) else listOf(
            LmsActivity(
                14, 1, LmsActivityType.INTERACTION, title = "向量与线性组合", createdAt = "2026-09-01T00:00:00Z",
                interactionMaterial = LmsInteractionMaterial(3, true, true, listOf(
                    LmsInteractionGroup("00:02:15", listOf(10, 11)), LmsInteractionGroup("00:06:40", listOf(12)),
                )),
            ),
            LmsActivity(11, 1, LmsActivityType.MATERIAL, title = "第一章课件", createdAt = "2026-10-01T00:00:00Z"),
            LmsActivity(12, 1, LmsActivityType.ONLINE_VIDEO, title = "第一章视频", createdAt = "2026-10-02T00:00:00Z"),
            LmsActivity(13, 1, LmsActivityType.MATERIAL, title = "第二章课件", createdAt = "2026-10-03T00:00:00Z",
                uploads = listOf(LmsUpload(id = 7, referenceId = 22, name = "例题.pdf"))),
        )
        override suspend fun myCourses() = listOf(LmsCourseSummary(id = 1, name = "线性代数"), LmsCourseSummary(id = 2, name = "军事理论"))
        override suspend fun courseActivities(courseId: Int) = activities.filter { it.courseId == courseId }
        override suspend fun activityDetail(activityId: Int, brief: LmsActivity?) =
            homeworkResult?.await() ?: activities.first { it.id == activityId }
        override val supportsMessages = true
        override suspend fun unreadNotificationCount() = 3
        override suspend fun todos() = emptyList<LmsTodo>()

        var history = emptyList<LmsClassroomItem>()
        var pending = emptyList<LmsClassroomItem>()
        var waitCurrent: CompletableDeferred<Unit>? = null
        var waitAnswer: CompletableDeferred<Unit>? = null
        var submissionResult = LmsRollcallResult.SUCCESS
        var expectedCode = "0123"
        var nativeSubmission = true
        override val classroom = if (!extras) null else object : LmsClassroomSource {
            override suspend fun currentRollcalls(courseId: Int): List<LmsClassroomItem> {
                waitCurrent?.await()
                return reply("currentRollcalls", pending)
            }
            override suspend fun classroomQuizzes(courseId: Int) =
                replyList("classroomQuizzes", LmsClassroomItem("课堂练习", action = LmsClassroomAction("classroom", 12)))
            override suspend fun classroomQuizDetail(courseId: Int, activityId: Int) =
                reply("classroomQuizDetail", LmsClassroomQuizDetail(status = "进行中", timed = true, durationSeconds = 300, subjectCount = 3))
            override suspend fun classroomQuizResult(courseId: Int, activityId: Int) =
                reply("classroomQuizResult", LmsClassroomQuizResult(answeredCount = 2))
            override suspend fun interactionSubmission(activityId: Int) =
                reply("interactionSubmission", LmsInteractionSubmission(
                    finished = true, score = 5.0, answeredCount = 3, subjectCount = 3, answeredSubjectIds = setOf(10, 11, 12),
                    answers = listOf(
                        LmsInteractionAnswer("零向量与单位向量正交吗？", listOf("是")),
                        LmsInteractionAnswer("选择线性无关的向量组", listOf("甲组")),
                        LmsInteractionAnswer("向量空间的维数", listOf("3")),
                    ),
                ))
            override val submitNumberRollcall: (suspend (LmsNumberRollcall, String) -> LmsRollcallResult)?
                get() = if (!nativeSubmission) null else { target, code ->
                    assertTrue((pending + history).any { it.numberRollcall == target })
                    assertEquals(expectedCode, code)
                    val receipt = reply("answer", submissionResult)
                    waitAnswer?.await()
                    if (receipt == LmsRollcallResult.SUCCESS) pending = emptyList()
                    receipt
                }
            override suspend fun rollcalls(courseId: Int) = replyList("rollcalls", LmsClassroomItem("第三周点名", status = "已签到")) + history
            override suspend fun ongoingInteractions(courseId: Int) = replyList<LmsClassroomItem>("ongoingInteractions")
            override suspend fun interactions(courseId: Int) = replyList("interactions", LmsClassroomItem("随堂投票"))
        }
        override val studyStats = if (!extras) null else object : LmsStudyStatsSource {
            override suspend fun studentStats(courseId: Int) = reply("studentStats", LmsStudyStats(
                completeness = "82%", studentCount = 96,
                student = LmsStudyRatios(homework = "90%"), course = LmsStudyRatios(homework = "78%"),
            ))
            override suspend fun myCompleteness(courseId: Int) = reply("myCompleteness", "80%")
        }
        override val courseTools = if (!extras) null else object : LmsCourseTools {
            override suspend fun aiCapabilities(courseId: Int) = replyList("aiCapabilities", "智能问答", "章节摘要")
            override suspend fun assistant(courseId: Int) = reply("assistant", "本课助手可以回答课程问题")
            override suspend fun nodes(courseId: Int) = replyList("nodes", LmsToolEntry(1, "向量空间"))
            override suspend fun nodeDetail(id: Int) = reply("nodeDetail", "定义与性质")
            override suspend fun corrections(courseId: Int) = replyList("corrections", LmsToolEntry(1, "第 2 题", notebookId = 3))
            override suspend fun subject(id: Int) = reply("subject", "题目")
            override suspend fun notebook(id: Int) = reply("notebook", "练习")
        }
        override val supportsLearningRecords = extras
        override suspend fun recentCourses() = replyList("recentCourses", LmsCourseSummary(id = 3, name = "往年课程"))
        override suspend fun coursewareQuizzes(activityId: Int, onlineVideo: Boolean): List<LmsCoursewareQuiz> {
            assertFalse(onlineVideo)
            return if (activityId == 13) replyList(
                "coursewareQuizzes",
                LmsCoursewareQuiz(1, "", uploadReferenceId = 22, subjectCount = 3, submittedTimes = 2, hasSubmission = true),
                LmsCoursewareQuiz(2, "巩固", subjectCount = 1, hasSubmission = false),
            ) else replyList("coursewareQuizzes", LmsCoursewareQuiz(1, "", timeSeconds = 30))
        }
        override suspend fun quizSubmission(quizId: Int, onlineVideo: Boolean): LmsQuizSubmission {
            assertFalse(onlineVideo)
            assertEquals(1, quizId)
            return reply("quizSubmission", LmsQuizSubmission(score = 5.0))
        }
        override suspend fun unplayedSegments(activityId: Int) = replyList("unplayedSegments", LmsUnplayedSegment(65, 130))

        override suspend fun userSubmitCount(activityId: Int) = 0
        override suspend fun htmlToPlainText(html: String) = html
        override suspend fun uploadBytes(upload: LmsUpload): ByteArray? = null
        override suspend fun saveDownload(job: LmsDownloadJob) = LmsDownloadResult.Failed
        override val supportsVideoQueue = false
        override suspend fun queueReplayVideos(courseName: String, activityTitle: String, activityId: Int, videos: List<LmsReplayVideo>) = 0
        override fun publicPathLabel() = ""
    }
}
