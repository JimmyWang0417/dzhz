package com.xjtu.toolbox.auth

import com.xjtu.toolbox.html.dom.HtmlDom
import com.xjtu.toolbox.html.dom.HtmlElement

internal object CasForm {
    private val mfaEnabledPattern = """["']?mfaEnabled["']?\s*[:=]\s*["']?(true|false)["']?""".toRegex()

    fun extractExecutionValue(html: String): String = extractHiddenInput(html, "execution")

    fun extractHiddenInput(html: String, name: String): String =
        HtmlDom.parseDocument(html).inputValue(name)

    fun extractMfaEnabled(html: String): Boolean =
        mfaEnabledPattern.find(html)?.groupValues?.get(1) != "false"

    fun extractAlertMessage(html: String): String? {
        val doc = HtmlDom.parseDocument(html)
        val vueAlert = doc.selectFirst("el-alert")
        vueAlert?.attr("title")?.takeIf { it.isNotBlank() }?.let { return it }
        vueAlert?.text()?.takeIf { it.isNotBlank() }?.let { return it }

        val alert = doc.elements().firstOrNull {
            it.hasClass("alert-danger") || it.hasClass("errors") || it.attr("id") == "errorMessage"
        }
        return alert?.text()?.takeIf { it.isNotBlank() }
    }

    fun extractAccountChoices(html: String): List<AccountChoice> {
        val doc = HtmlDom.parseDocument(html)
        val vueChoices = doc.elements().filter { it.tag == "div" && it.hasClass("account-wrap") }.mapNotNull { wrap ->
            val name = wrap.elements().firstOrNull { it.tag == "div" && it.hasClass("name") }?.text()?.trim().orEmpty()
            val label = wrap.elements().firstOrNull { it.tag == "el-radio" && it.hasClass("checkbox-radio") }
                ?.attr("label").orEmpty()
            label.takeIf { it.isNotBlank() }?.let { AccountChoice(name.ifEmpty { label }, label) }
        }.toList()
        if (vueChoices.isNotEmpty()) return vueChoices

        return doc.elements().filter {
            it.isInputNamed("username") && (it.attributeEquals("type", "radio") || it.attributeEquals("type", "hidden"))
        }.mapNotNull { input ->
            val label = input.attr("value")
            label.takeIf { it.isNotBlank() }?.let { AccountChoice(input.parent?.text() ?: label, label) }
        }.toList()
    }
}

internal fun HtmlElement.inputValue(name: String): String =
    elements().firstOrNull { it.isInputNamed(name) }?.attr("value").orEmpty()

private fun HtmlElement.isInputNamed(name: String): Boolean = tag == "input" && attributeEquals("name", name)

private fun HtmlElement.attributeEquals(attribute: String, value: String): Boolean =
    attr(attribute).equals(value, ignoreCase = true)
