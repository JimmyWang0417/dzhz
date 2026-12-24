package com.xjtu.toolbox.hello

/**
 * 学生档案。字段取自 `hello.xjtu.edu.cn` 的 `/yingxin/user/afterLogin`。
 *
 * **刻意不收录 `idNumber`（身份证号）。** 接口确实会返回完整身份证号，但本 App
 * 没有任何功能需要它，展示或落盘都只会凭空增加一份敏感数据的泄露面。同理
 * 未收录 `examNumber`。
 *
 * 会序列化进 DataCache，字段名即缓存格式——改名会让旧缓存的这一项丢失直到下次刷新。
 */
@kotlinx.serialization.Serializable
data class HelloProfile(
    val name: String = "",
    val sno: String = "",
    /** 1=男 2=女，其他值按未知处理 */
    val sex: Int = 0,
    val birthdate: String = "",
    val grade: Int = 0,
    val campusName: String = "",
    /** 书院（本科生特有，与学院并列） */
    val academyName: String = "",
    /** 学院 */
    val departmentName: String = "",
    val professionName: String = "",
    val className: String = "",
    /** 学制年数 */
    val schoolingLen: Int = 0,
    val enterSchoolDate: String = "",
    /** 校园卡号 */
    val cardId: String = "",
    val pictureUrl: String = "",
    val classTeacherName: String = "",
    val classTeacherPhone: String = "",
    val counselorName: String = "",
    val counselorPhone: String = "",
    val counselorOffice: String = "",
    /** 本条数据的抓取时刻，用于"多久前更新"与静默刷新判定 */
    val fetchedAt: Long = 0L,
) {

    /** 同一账号内，过期时仍可先展示旧档案，再尝试刷新。 */
    fun isFreshAt(now: Long): Boolean = fetchedAt > 0 && now - fetchedAt in 0 until REFRESH_AFTER_MS

    companion object {
        const val REFRESH_AFTER_MS = 12L * 60 * 60 * 1000L
    }

    /** 有没有值得展示的内容——全空时不渲染卡片，避免出现一张空壳。 */
    fun hasContent(): Boolean =
        name.isNotBlank() || departmentName.isNotBlank() || className.isNotBlank()

    /** 辅导员/班主任任一有名字才值得单独成卡。 */
    fun hasMentor(): Boolean =
        counselorName.isNotBlank() || classTeacherName.isNotBlank()
}
