// l10n-ignore-file (upstream caption keys & demo fixture)
package com.xjtu.toolbox.profile

import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.ss.SsProfileApi

/**
 * 学工系统「基本信息」的取数口：基本信息、家庭成员、教育经历，全部现取，借智慧社区的会话。
 * 这里是敏感字段唯一的取数路径——个人与敏感级不落盘、不打日志，取完只活在内存里；
 * 只有公开级另存一份进账号缓存，打开页面先显示、没网也能看。
 */
internal object StudentInfoSource {
    fun cachedPublic(context: android.content.Context, accountId: String): StudentInfoDoc? =
        if (accountId.isBlank()) null else StudentInfoCache.cachedPublic(com.xjtu.toolbox.data.DataCache(context, accountId))

    fun demo(student: com.xjtu.toolbox.demo.DemoStudent): StudentInfoDoc {
        val fields = listOf(
            "姓名" to student.name, "学号" to student.studentId, "学院" to student.department,
            "专业" to student.major, "书院" to student.academy, "校区" to student.campus,
            "年级" to "${student.grade}级", "学制" to "${student.schoolingYears}年", "班级" to student.className,
            "校园卡号" to student.cardNumber,
        ).map { (caption, value) -> StudentInfoField(caption, caption, value, StudentInfoPrivacy.levelOf(caption)) }
        return StudentInfoDoc(listOf(StudentInfoPart("基本信息", listOf(fields), false)))
    }


    /** 未登录统一认证或学工系统不可用时返回 null；学校拒绝的栏目按缺省跳过。 */
    suspend fun fetch(loginState: AppLoginState): StudentInfoDoc? {
        val manager = loginState.sessionManager ?: return null
        val loaded = try {
            // 用户展开卡片才算主动看资料；撞上短信验证时静默退出，不发短信不弹窗
            val site = manager.ensureSite(LoginType.SS, userInitiated = true, silent = true)
            SsProfileApi(site).load(SsProfileApi.Part.entries)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
        return studentInfoDoc(loaded)
    }
}
