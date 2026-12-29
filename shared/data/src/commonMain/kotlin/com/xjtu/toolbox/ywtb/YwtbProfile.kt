package com.xjtu.toolbox.ywtb

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.auth.YwtbHeaders
import com.xjtu.toolbox.util.requireObj
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.safeParseJsonObject

data class UserInfo(
    val userName: String,
    val userUid: String,
    val identityTypeName: String,
    val organizationName: String
)

/** 一网通办本人资料。站点会话单独注入身份令牌。 */
object YwtbProfile {
    const val URL = "https://authx-service.xjtu.edu.cn/personal/api/v1/personal/me/user"
    val headers = mapOf(
        YwtbHeaders.DEVICE to "PC",
        YwtbHeaders.TERMINAL to "PC",
        "Referer" to "https://ywtb.xjtu.edu.cn/main.html",
    )

    fun parse(responseCode: Int, body: String): UserInfo {
        val json = body.safeParseJsonObject()

        if (responseCode != 200) {
            throw RuntimeException(json.get("message")?.stringValue ?: SharedDataStrings.current.commonServerError)
        }

        val data = json.requireObj("data")
        val attributes = data.requireObj("attributes")

        return UserInfo(
            userName = attributes.get("userName")?.stringValue ?: data.get("username")?.stringValue ?: "",
            userUid = attributes.get("userUid")?.stringValue ?: "",
            identityTypeName = attributes.get("identityTypeName")?.stringValue ?: "",
            organizationName = attributes.get("organizationName")?.stringValue ?: ""
        )
    }
}
