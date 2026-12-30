// l10n-ignore-file (upstream caption keys & demo fixture)
package com.xjtu.toolbox.profile

import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.ss.SsProfileApi

/**
 * 学工系统「基本信息」的取数口：基本信息、家庭成员、教育经历，全部现取，借智慧社区的会话。
 * 这里是敏感字段唯一的取数路径——个人与敏感级不落盘、不打日志，取完只活在内存里；
 * 只有公开级另存一份进账号缓存，打开页面先显示、没网也能看。
 */
internal object StudentInfoSource {
    private const val PUBLIC_CACHE = "student_info_public"

    @kotlinx.serialization.Serializable
    private data class CachedField(val caption: String, val code: String, val value: String)

    /** 上次存下的公开级字段（不论多久前），拼成只有一栏基本信息的文档；没有就是 null。 */
    fun cachedPublic(context: android.content.Context, accountId: String): StudentInfoDoc? {
        if (accountId.isBlank()) return null
        val fields = com.xjtu.toolbox.data.DataCache(context, accountId).readStale<List<CachedField>>(PUBLIC_CACHE)
            ?.map { StudentInfoField(it.caption, it.code, it.value, StudentFieldLevel.PUBLIC) }
            ?.takeIf { it.isNotEmpty() } ?: return null
        return StudentInfoDoc(listOf(StudentInfoPart(SsProfileApi.Part.BASE.title, listOf(fields), restricted = false)))
    }

    /** 只存基本信息里的公开级；个人与敏感级、家庭成员与教育经历一律不写盘。 */
    fun savePublic(context: android.content.Context, accountId: String, doc: StudentInfoDoc) {
        if (accountId.isBlank()) return
        val fields = doc.parts.filterNot { it.restricted }.flatMap { it.rows.flatten() }
            .filter { it.level == StudentFieldLevel.PUBLIC }
            .map { CachedField(it.caption, it.code, it.value) }
        com.xjtu.toolbox.data.DataCache(context, accountId).write(PUBLIC_CACHE, fields)
    }

    fun demo(student: com.xjtu.toolbox.demo.DemoStudent): StudentInfoDoc {
        val fields = listOf(
            "姓名" to student.name, "学号" to student.studentId, "学院" to student.department,
            "专业" to student.major, "书院" to student.academy, "校区" to student.campus,
            "年级" to "${student.grade}级", "学制" to "${student.schoolingYears}年", "班级" to student.className,
            "校园卡号" to student.cardNumber,
        ).map { (caption, value) -> StudentInfoField(caption, caption, value, StudentInfoPrivacy.levelOf(caption)) }
        return StudentInfoDoc(listOf(StudentInfoPart("基本信息", listOf(fields), false)))
    }


    /** 保留登录失败的类型供档案页提示。遇到短信认证时仍静默退出。 */
    suspend fun load(loginState: AppLoginState): StudentInfoDoc? {
        val manager = loginState.sessionManager ?: throw AuthExpiredException()
        val site = manager.ensureSite(LoginType.SS, userInitiated = true, silent = true)
        return studentInfoDoc(SsProfileApi(site).load(SsProfileApi.Part.entries))
    }

    /** 小岱仅需要知道资料是否可用。 */
    suspend fun fetch(loginState: AppLoginState): StudentInfoDoc? = try {
        load(loginState)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
