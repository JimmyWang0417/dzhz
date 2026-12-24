package com.xjtu.toolbox.auth

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Test

class CasFormTest {

    @Test
    fun `inputs use the first matching element and preserve decoded values`() {
        val html = """
            <html><head><script>const fake = '<input name=execution value=script>'</script></head>
            <body>
              <!-- <input name=execution value=comment> -->
              <textarea><input name=execution value=sample></textarea>
              <form id="fm1" action="/cas/login">
                <INPUT NAME='Execution' VALUE=' demo&amp;next&#x3d;1 '>
                <input name=execution value=duplicate>
                <input value=sample-state name=secState>
                <input name='_eventId' value=submit>
                <input name=submit value="Login1">
                <input name=empty>
              </form>
            </body></html>
        """.trimIndent()

        assertEquals(" demo&next=1 ", CasForm.extractExecutionValue(html))
        val doc = Jsoup.parse(html)
        for (name in listOf("execution", "secState", "_eventId", "submit", "empty", "missing")) {
            val expected = doc.selectFirst("input[name=$name]")?.attr("value").orEmpty()
            assertEquals(name, expected, CasForm.extractHiddenInput(html, name))
        }
        assertEquals("duplicate", CasForm.extractExecutionValue("<input name=' Execution ' value=first><input name=execution value=duplicate>"))
        assertEquals("", CasForm.extractExecutionValue("<form></form>"))
        assertEquals("", CasForm.extractExecutionValue("<input name=execution><input name=execution value=later>"))

        val incomplete = "<input name=execution value=unfinished"
        assertEquals(Jsoup.parse(incomplete).selectFirst("input")?.attr("value").orEmpty(), CasForm.extractExecutionValue(incomplete))
    }

    @Test
    fun `MFA reads both script formats and defaults to enabled`() {
        assertEquals(false, CasForm.extractMfaEnabled("""<script>globalConfig = eval('({"mfaEnabled": "false"})');</script>"""))
        assertEquals(true, CasForm.extractMfaEnabled("<script>globalConfig.mfaEnabled = true;</script>"))
        assertEquals(false, CasForm.extractMfaEnabled("<script>mfaEnabled = false; mfaEnabled = true;</script>"))
        assertEquals(true, CasForm.extractMfaEnabled("<script>globalConfig = {};</script>"))
    }

    @Test
    fun `Vue account choices take precedence and use label for empty display names`() {
        val html = """
            <form id="fm1">
              <label>Legacy option <input name=username type=radio value=legacy></label>
              <div class="account-wrap"><div class=name>No usable label</div><el-radio class=checkbox-radio></el-radio></div>
              <div class="panel ACCOUNT-WRAP">
                <div class=name>Demo&nbsp;<strong>Student</strong> <span>&amp; Guest</span></div>
                <el-radio class="choice checkbox-radio" label="demo&#45;1"></el-radio>
                <el-radio class=checkbox-radio label=ignored></el-radio>
              </div>
              <div class=account-wrap><div class=name> </div><el-radio class=checkbox-radio label="demo-2"></el-radio></div>
            </form>
        """.trimIndent()

        assertEquals(listOf(AccountChoice("Demo Student & Guest", "demo-1"), AccountChoice("demo-2", "demo-2")), jsoupChoices(html))
        assertEquals(jsoupChoices(html), CasForm.extractAccountChoices(html))
    }

    @Test
    fun `legacy radio and hidden choices take their immediate parents text in document order`() {
        val html = """
            <form id="fm1">
              <div class=account-wrap><el-radio class=checkbox-radio label=" "></el-radio></div>
              <div><input name=username type=hidden value=synthetic-hidden></div>
              <label><input name=USERNAME TYPE='RADIO' VALUE="sample&amp;1">Demo <span>Student</span><br>Round 1</label>
              <label>Skip <input name=username type=radio value=" "></label>
              <label>Skip <input name=username type=text value=sample-text></label>
              <label>Demo <span>Guest</span><input name=username type=hidden value=sample-guest></label>
            </form>
        """.trimIndent()

        assertEquals(
            listOf(
                AccountChoice("", "synthetic-hidden"),
                AccountChoice("Demo Student Round 1", "sample&1"),
                AccountChoice("Demo Guest", "sample-guest"),
            ),
            jsoupChoices(html),
        )
        assertEquals(jsoupChoices(html), CasForm.extractAccountChoices(html))
        assertEquals(emptyList<AccountChoice>(), CasForm.extractAccountChoices("<input name=username type=text>"))

        val omittedBody = "<title>Separate title</title><input name=username type=hidden value=synthetic>"
        assertEquals(jsoupChoices(omittedBody), CasForm.extractAccountChoices(omittedBody))
    }

    @Test
    fun `Vue alerts preserve attribute whitespace and fall back to normalized text`() {
        assertAlert("""<div class=errors>Old error</div><el-alert title="  Demo &amp; error  ">Body</el-alert>""", "  Demo & error  ")
        assertAlert("<el-alert title=' '><span>示例&nbsp;错误</span><br>请重试<div>说明</div>完成</el-alert>", "示例 错误 请重试 说明 完成")
        assertAlert("<el-alert/><div class=errors>示例错误</div><el-alert title=ignored></el-alert>", "示例错误")
    }

    @Test
    fun `legacy alerts select the first match in document order`() {
        assertAlert("<p id=errorMessage>示例&#58; <strong>验证码错误</strong></p><p class=alert-danger>Later</p>", "示例: 验证码错误")
        assertAlert("<div class='message ALERT-DANGER'>第一条</div><div class=errors>第二条</div>", "第一条")
        assertAlert("<div class=errors>&nbsp;</div><div id=errorMessage>Later</div>", null)
        assertAlert("<p>普通页面</p>", null)
    }

    @Test
    fun `safety verification supports the title script and localized markers`() {
        val fields = "<input name=secState value=demo><input name=execution value=sample><input name=_eventId value=submit>"
        for (marker in listOf(
            "<head><title>Safety &#86;erify</title></head>",
            "<script>const endpoint = '/cas/sec/initByType';</script>",
            """<script>const endpoint = '\/cas\/sec\/initByType';</script>""",
            "<h1>选择安全认证</h1>",
            "<h1>二次认证</h1>",
        )) {
            assertPages(true, true, "$marker<form id='fm1'>$fields</form>")
        }
    }

    @Test
    fun `page detection requires populated fields inside fm1 and retains the login markers`() {
        val execution = "<input name=execution value=sample>"
        val submit = "<input name=_eventId value=submit>"
        val state = "<input name=secState value=demo>"
        val title = "<title>Safety Verify</title>"
        assertPages(false, false, "$title$FORM_START$execution$state</form>$submit")
        assertPages(false, false, "$title$FORM_START$execution<input name=secState value=''>$state$submit</form>")
        assertPages(false, false, "$FORM_START$execution$state$submit</form>")
        assertPages(false, false, "<!-- <title>Safety Verify</title> -->$FORM_START$execution$state$submit</form>")
        assertPages(false, false, "$title<form id='FM1'>$execution$state$submit</form>")
        assertPages(false, true, """<form id="fm1" action="/cas/login"><input name="execution" value="demo"></form>""")
        assertPages(false, false, """<form id="fm1"><input name="execution" value="demo"></form>""")
        assertPages(false, false, "<h1>普通业务页面</h1>")
        assertPages(false, false, " \n ")
    }

    private fun assertAlert(html: String, expected: String?) {
        val doc = Jsoup.parse(html)
        val alert = doc.selectFirst("el-alert")
        val jsoupText = alert?.attr("title")?.takeIf { it.isNotBlank() }
            ?: alert?.text()?.takeIf { it.isNotBlank() }
            ?: doc.selectFirst(".alert-danger, .errors, #errorMessage")?.text()?.takeIf { it.isNotBlank() }
        assertEquals(expected, jsoupText)
        assertEquals(jsoupText, CasForm.extractAlertMessage(html))
    }

    private fun jsoupChoices(html: String): List<AccountChoice> {
        val doc = Jsoup.parse(html)
        val modern = doc.select("div.account-wrap").mapNotNull { wrap ->
            val name = wrap.selectFirst("div.name")?.text()?.trim().orEmpty()
            val label = wrap.selectFirst("el-radio.checkbox-radio")?.attr("label").orEmpty()
            label.takeIf { it.isNotBlank() }?.let { AccountChoice(name.ifEmpty { label }, label) }
        }
        if (modern.isNotEmpty()) return modern
        return doc.select("input[name=username][type=radio], input[name=username][type=hidden]").mapNotNull { input ->
            val label = input.attr("value")
            label.takeIf { it.isNotBlank() }?.let { AccountChoice(input.parent()?.text() ?: label, label) }
        }
    }

    private fun assertPages(safetyVerify: Boolean, authFailure: Boolean, html: String) {
        val doc = Jsoup.parse(html)
        val form = doc.selectFirst("#fm1")
        val hasFields = listOf("secState", "execution", "_eventId").all { name ->
            form?.selectFirst("input[name=$name]")?.attr("value")?.isNotEmpty() == true
        }
        val jsoupSafetyVerify = hasFields && ("Safety Verify" in doc.selectFirst("title")?.text().orEmpty() ||
            "/cas/sec/initByType" in html || "\\/cas\\/sec\\/initByType" in html ||
            "选择安全认证" in html || "二次认证" in html)
        val oldLoginCheck = "id=\"fm1\"" in html && "name=\"execution\"" in html &&
            ("login.xjtu.edu.cn" in html || "cas/login" in html || "统一身份认证" in html)
        assertEquals(safetyVerify, jsoupSafetyVerify)
        assertEquals(authFailure, jsoupSafetyVerify || oldLoginCheck)
        assertEquals(jsoupSafetyVerify, CasLoginPages.isSafetyVerifyPage(html))
        assertEquals(jsoupSafetyVerify || oldLoginCheck, CasLoginPages.isAuthFailureResponse(html))
    }

    private companion object {
        const val FORM_START = "<form id='fm1'>"
    }
}
