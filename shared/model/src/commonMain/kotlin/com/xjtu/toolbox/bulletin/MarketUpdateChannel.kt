package com.xjtu.toolbox.bulletin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 本应用的系统更新面板。没有包名、下载地址或深链输入，远端公告不能改变打开目标。 */
class MarketUpdateChannel(
    override val id: String,
    private val checkCurrentApp: suspend () -> String,
    private val showUpdateDialog: suspend () -> Boolean,
) : MobileUpdateChannel {
    private val versionPattern = Regex("""[0-9]+(?:\.[0-9]+){1,3}(?:-(?:beta|dev)\.[1-9][0-9]*)?""")

    override suspend fun latest(): MobileRelease? {
        val response = checkCurrentApp()
        if (response == "current") return null
        val fields = Json.parseToJsonElement(response).jsonObject
        require(fields.keys == setOf("version", "code"))
        val name = fields.getValue("version").jsonPrimitive
        val code = fields.getValue("code").jsonPrimitive
        require(name.isString && name.content.matches(versionPattern) && !code.isString)
        return MobileRelease(name.content, code.content.toInt().also { require(it > 0) })
    }

    override suspend fun open(release: MobileRelease) = showUpdateDialog()
}
