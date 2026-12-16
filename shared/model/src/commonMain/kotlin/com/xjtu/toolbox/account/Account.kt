package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.AccountType
import kotlinx.serialization.Serializable

/**
 * 一个已记录的校园账号。`accountId` 即学号/手机号，全局唯一且稳定，
 * 作为该账号所有命名空间存储的根键。
 *
 * 密码与设备指纹等敏感字段以明文内存形态持有，落盘由 [AccountStore] 用
 * EncryptedSharedPreferences 加密；不在此处自行处理加解密。
 */
@Serializable
data class Account(
    val accountId: String = "",
    val password: String = "",
    val accountType: AccountType = AccountType.UNDERGRADUATE,
    /** YWTB 全名缓存，欢迎卡片秒显示。 */
    val nickname: String? = null,
    /** CAS 设备信任指纹；按账号独立以避免账号间误用触发 MFA。 */
    val fpVisitorId: String? = null,
    /** RSA 公钥缓存（CAS 登录用，24h 有效）。 */
    val rsaPublicKey: String? = null,
    val rsaKeyTime: Long = 0L,
    /** 上次切换到此账号的时间，用于账号管理页排序。 */
    val lastUsedAt: Long = 0L,
)

/**
 * 还在有效期内的 RSA 公钥缓存，过期（或没记时间）返回 null，让登录时重新向统一认证拉一次。
 * 学校换了公钥而缓存一直不过期的话，正确的密码会一直被判错。
 */
fun Account.freshRsaPublicKey(nowMs: Long): String? {
    val key = rsaPublicKey ?: return null
    val age = nowMs - rsaKeyTime
    return key.takeIf { rsaKeyTime > 0L && age in 0 until RSA_KEY_TTL_MS }
}

/** RSA 公钥缓存的有效期：24 小时。 */
const val RSA_KEY_TTL_MS: Long = 24L * 60 * 60 * 1000
