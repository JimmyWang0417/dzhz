// l10n-ignore-file
package com.xjtu.toolbox.ss

import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.io.IOException

/**
 * 学工系统「基本信息」（ss.xjtu.edu.cn 的 jbxxapp）只读取数。
 * 借智慧社区的会话：同一站点、同一份统一认证；每次读取前按原站顺序把本应用的学生角色切上
 * （getAppConfig → changeAppRole → setXgCommonAppRole），否则接口一律无权限。
 * 字段标题与可见性取自学校的表单元数据和字段配置，不在本地写映射。
 */
class SsProfileApi(private val site: SiteChannel) {

    enum class Part(val title: String, val module: String, val model: String, val path: String, val extend: Int = 0) {
        BASE("基本信息", "modules/wdxx.do", "bjxsjbxxbd", "getStuBaseInfo"),
        FAMILY("家庭成员", "modules*baseInfo/jbxx.do", "xsjtcybd", "getStuFamilyInfo"),
        EDUCATION("教育经历", "modules*baseInfo/jbxx.do", "xsjyjlbd", "getStuExtendInfo", 3),
    }

    data class Field(val code: String, val caption: String, val value: String)

    /** 每个栏目的记录（基本信息一条，其余多条）；学校拒绝的栏目不出现在结果里。 */
    suspend fun load(parts: List<Part>): Map<Part, List<List<Field>>> = withContext(Dispatchers.IO) {
        val student = enter()
        // 字段配置取不到 ≠ 没有配置：取不到时基本信息、家庭成员整栏不出，免得学校隐藏的字段露出来
        val fieldSet = optionalSection { call(FIELD_SET, student) as? JsonObject }
        parts.mapNotNull { part ->
            if (fieldSet == null && part != Part.EDUCATION) null
            else optionalSection { part to records(part, student, fieldSet) }
        }.toMap()
    }

    private inline fun <T> optionalSection(fetch: () -> T): T? = try {
        fetch()
    } catch (e: CancellationException) {
        throw e
    } catch (e: MfaRequiredException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun records(part: Part, student: String, fieldSet: JsonObject?): List<List<Field>> {
        val rules = (fieldSet?.get(if (part == Part.BASE) "JBXX" else "JTCY") as? JsonArray)
            ?.filterIsInstance<JsonObject>().orEmpty()
            .takeIf { part != Part.EDUCATION }.orEmpty()
        // 学校有字段配置时以它为准（会把模型里默认隐藏的字段放出来），没有才看模型自己的 hidden
        val fields = controls(part).filter { field ->
            val name = field.text("name")
            val visible = if (rules.isEmpty()) field.prop("hidden") !in setOf("true", "1")
            else rules.firstOrNull { it.text("ZDDM") == name }?.text("SFYC")?.let { it != "1" } == true
            name.isNotBlank() && name != "XSZP" && visible
        }
        val data = call(dataPath(part), student, part.extend)
        val rows = when (data) {
            is JsonObject -> listOf(data)
            is JsonArray -> data.filterIsInstance<JsonObject>().filter { it.text("BGBZ") != "3" }
            else -> throw IOException("学工系统没有返回${part.title}")
        }
        return rows.map { row ->
            fields.mapNotNull { field ->
                val name = field.text("name")
                // 栏目名空着、或只是一串字段代码（如 JBQK_1）的字段不是给人看的，不显示
                val caption = field.prop("caption").trim().takeUnless { it.isEmpty() || CODE_LIKE.matches(it) }
                    ?: return@mapNotNull null
                val value = row.text("${name}_DISPLAY").trim().ifBlank { row.text(name).trim() }
                value.takeIf { it.isNotEmpty() }?.let { Field(name, caption, it) }
            }
        }.filter { it.isNotEmpty() }
    }

    private suspend fun controls(part: Part): List<JsonObject> {
        val root = post(part.module, mapOf("*json" to "1")) as? JsonObject ?: throw IOException("学工系统表单定义格式变化")
        val model = (root["models"] as? JsonArray)?.filterIsInstance<JsonObject>()?.firstOrNull { it.text("name") == part.model }
            ?: throw IOException("学工系统表单定义缺少 ${part.model}")
        return (model["controls"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    }

    /** 打开应用首页（统一认证已登录时自动跳回），取本人学号并切好学生角色。 */
    private suspend fun enter(): String {
        // 学工应用的登录与活动报名分开失效，站点探活只看后者。退回统一认证时在这里补登一次
        val reply = site.read(CasRequest(INDEX))
        val page = reply.text
        if (XJTULogin.isSafetyVerifyPage(page)) throw MfaRequiredException(site.siteName)
        if (!reply.isSuccessful) throw IOException("学工系统返回 HTTP ${reply.code}")
        if (!casAtSite(reply.url, HOST)) throw IOException("学工系统登录没有完成")
        val appId = Regex("""APPID\s*:\s*["'](\d+)["']""").find(page)?.groupValues?.get(1)
            ?: throw IOException("学工系统页面没有返回应用标识")
        val student = Regex(""""(?:USERID|userId)"\s*:\s*"([A-Za-z0-9_-]+)"""").find(page)?.groupValues?.get(1)
            ?: Regex("""(?:window\.)?xsbh\s*=\s*["']([A-Za-z0-9_-]+)["']""").find(page)?.groupValues?.get(1)
            ?: throw IOException("学工系统没有返回本人身份")
        val configUrl = "$CONFIG?appId=$appId&appName=$APP"
        val roles = ((raw(configUrl, emptyMap())["HEADER"] as? JsonObject)?.get("dropMenu") as? JsonArray)
            ?.filterIsInstance<JsonObject>().orEmpty()
        val role = (roles.filter { it.text("active") == "true" }.singleOrNull() ?: roles.singleOrNull())
            ?.text("id")?.takeIf(ROLE_ID::matches)
            ?: throw IOException("请先在学校系统选择可用学生角色")
        if (raw("$CHANGE_ROLE/$role.do", emptyMap()).text("success") != "true") {
            throw IOException("学工系统未确认应用角色")
        }
        val common = raw(COMMON_ROLE,
            mapOf("requestParamStr" to buildJsonObject { put("ROLEID", role) }.toString()))
        if (common.text("returnCode") != OK) throw IOException("学工系统未确认学生角色")
        return student
    }

    private suspend fun call(path: String, student: String, extend: Int = 0): JsonElement? {
        val params = buildJsonObject { if (extend > 0) put("TYPE", extend); put("XSBH", student) }
        val root = post(path, mapOf("requestParamStr" to params.toString())) as? JsonObject
            ?: throw IOException("学工系统返回格式异常")
        return root["data"]
    }

    private suspend fun post(path: String, params: Map<String, String>): JsonElement {
        val root = request("$BASE/$path", params)
        if (root is JsonObject) {
            val code = root.text("code")
            val returnCode = root.text("returnCode")
            if ((code.isNotEmpty() && code != "0") || (returnCode.isNotEmpty() && returnCode != OK)) {
                throw IOException(root.text("msg").ifBlank { root.text("description") }.ifBlank { "学工系统请求失败" })
            }
        }
        return root
    }

    private suspend fun raw(url: String, params: Map<String, String>): JsonObject =
        request(url, params) as? JsonObject ?: throw IOException("学工系统角色配置格式变化")

    private suspend fun request(url: String, params: Map<String, String>): JsonElement {
        val headers = mapOf("Referer" to INDEX, "X-Requested-With" to "XMLHttpRequest")
        // 学校会用 403 拒绝个别栏目，那不是登录失效，不重登
        val reply = site.send(CasRequest(url, headers, params.toList()), SiteCall.RAW)
        if (!reply.isSuccessful) throw IOException("学工系统返回 HTTP ${reply.code}")
        val text = reply.text
        return runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: throw IOException("学工系统返回格式异常")
    }

    private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** EMAP 控件属性：`form.` 前缀的覆盖值优先。 */
    private fun JsonObject.prop(key: String) = text("form.$key").ifEmpty { text(key) }

    internal companion object {
        private const val HOST = SsLogin.HOST
        private const val SYS = SsLogin.SYS
        const val APP = "jbxxapp"
        const val BASE = "$SYS/$APP"
        const val INDEX = "$BASE/*default/index.do"
        const val CONFIG = "$SYS/swpubapp/indexmenu/getAppConfig.do"
        const val COMMON_ROLE = "$SYS/swpubapp/userinfo/setXgCommonAppRole.do"
        const val CHANGE_ROLE = "$SYS/funauthapp/api/changeAppRole/$APP"
        val ROLE_ID = Regex("[A-Za-z0-9_-]+")
        const val FIELD_SET = "modules/infoStudent/getStuFieldSet.do"
        fun dataPath(part: Part) = "modules/infoStudent/${part.path}.do"
        private const val OK = "#E000000000000"
    }
}

/** 只由大写字母、数字、下划线组成且带下划线或数字的栏目名（JBQK_1）是字段代码；「QQ」这种正常名字不算。 */
private val CODE_LIKE = Regex("(?=.*[_0-9])[A-Z0-9_]+")
