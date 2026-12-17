package com.xjtu.toolbox.profile

import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.readStaleAs
import com.xjtu.toolbox.schedule.writeAs

object StudentInfoCache {
    /** 分区直接编码账号，避免两个不同的账号经文件名字符替换后共用一份缓存。 */
    fun publicStore(accountId: String): com.xjtu.toolbox.platform.KeyValueStore {
        require(accountId.isNotBlank())
        val id = com.xjtu.toolbox.platform.base64UrlEncode(accountId.encodeToByteArray())
        return com.xjtu.toolbox.platform.keyValueStore("student_info_public_$id", retainCorruptCopy = false)
    }

    private const val PUBLIC_CACHE = "student_info_public"

    @kotlinx.serialization.Serializable
    private data class CachedField(val caption: String, val code: String, val value: String)

    /** 上次存下的公开级字段（不论多久前），拼成只有一栏基本信息的文档；没有就是 null。 */
    fun cachedPublic(cache: ScheduleCacheStore): StudentInfoDoc? {
        val fields = cache.readStaleAs<List<CachedField>>(PUBLIC_CACHE)
            ?.filter { StudentInfoPrivacy.levelOf(it.caption) == StudentFieldLevel.PUBLIC }
            ?.map { StudentInfoField(it.caption, it.code, it.value, StudentFieldLevel.PUBLIC) }
            ?.takeIf { it.isNotEmpty() } ?: return null
        return StudentInfoDoc(listOf(StudentInfoPart("基本信息", listOf(fields), restricted = false)))
    }

    /** 只存基本信息里的公开级；个人与敏感级、家庭成员与教育经历一律不写盘。 */
    fun savePublic(cache: ScheduleCacheStore, doc: StudentInfoDoc) {
        val fields = doc.parts.filterNot { it.restricted }.flatMap { it.rows.flatten() }
            .filter { it.level == StudentFieldLevel.PUBLIC && StudentInfoPrivacy.levelOf(it.caption) == StudentFieldLevel.PUBLIC }
            .map { CachedField(it.caption, it.code, it.value) }
        cache.writeAs(PUBLIC_CACHE, fields)
    }
}
