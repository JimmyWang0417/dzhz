package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.hello.HelloProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginUserProfileTest {
    @Test
    fun `hello profile supplies the public student fields`() {
        val hello = HelloProfile(
            name = "档案姓名",
            sno = "2026123456",
            grade = 2026,
            campusName = "兴庆校区",
            academyName = "彭康书院",
            departmentName = "计算机学院",
            professionName = "计算机科学与技术",
            className = "计试61",
        )

        val profile = pluginUserProfile(hello)

        assertEquals("档案姓名", profile.name)
        assertEquals("2026123456", profile.studentId)
        assertEquals("计算机学院", profile.organization)
        assertEquals("计算机学院", profile.department)
    }

    @Test
    fun `partial hello cache leaves name and identity type empty`() {
        val json = Json.parseToJsonElement(
            pluginUserProfileJson(HelloProfile(name = "  ", departmentName = "计算机学院")),
        ).jsonObject
        val profile = json.getValue("profile").jsonObject

        assertTrue(json.getValue("ok").jsonPrimitive.content.toBoolean())
        assertEquals("", profile.getValue("name").jsonPrimitive.content)
        assertEquals("", profile.getValue("identityType").jsonPrimitive.content)
        assertEquals("计算机学院", profile.getValue("department").jsonPrimitive.content)
    }

    @Test
    fun `json exposes only the documented public fields`() {
        val json = Json.parseToJsonElement(
            pluginUserProfileJson(
                HelloProfile(
                    name = "张三", sno = "2026123456", birthdate = "2008-01-01",
                    cardId = "secret-card", pictureUrl = "https://secret/avatar",
                    classTeacherPhone = "10000", counselorPhone = "10086",
                ),
            ),
        ).jsonObject
        val profile = json.getValue("profile").jsonObject

        assertTrue(json.getValue("ok").jsonPrimitive.content.toBoolean())
        assertEquals(
            setOf(
                "name", "studentId", "identityType", "organization", "grade", "campus",
                "academy", "department", "major", "className",
            ),
            profile.keys,
        )
        val encoded = json.toString()
        for (secret in listOf("2008-01-01", "secret-card", "secret/avatar", "10000", "10086")) {
            assertFalse(encoded.contains(secret))
        }
    }

    @Test
    fun `empty caches return a stable unavailable error`() {
        for (hello in listOf(null, HelloProfile())) {
            val json = Json.parseToJsonElement(pluginUserProfileJson(hello)).jsonObject
            assertFalse(json.getValue("ok").jsonPrimitive.content.toBoolean())
            assertEquals("profile_unavailable", json.getValue("error").jsonPrimitive.content)
        }
    }

    @Test
    fun `install notices describe the actual isolation model`() {
        val dex = pluginInstallSecurityNotice(isWeb = false)
        val web = pluginInstallSecurityNotice(isWeb = true)

        assertTrue(dex.contains("同权限"))
        assertTrue(dex.contains("无法构成安全隔离"))
        assertFalse(web.contains("同权限"))
        assertTrue(web.contains("内置浏览器"))
    }
}
