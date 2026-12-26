package com.xjtu.toolbox.campus

import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.YwtbLogin
import com.xjtu.toolbox.auth.YwtbToken
import com.xjtu.toolbox.auth.campusIcon
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.auth.casText
import com.xjtu.toolbox.auth.readAuthenticated
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

/**
 * 用一网通办的登录态读它的只读接口，返回原文。令牌过期会重登一次再读。
 * [headers] 的参数是令牌里的学号，要写进请求头。
 */
suspend fun IosCampusSession.ywtbRead(
    url: String,
    body: String,
    headers: (subject: String?) -> Map<String, String>,
): String {
    require(url.startsWith("https://ywtb.xjtu.edu.cn/"))
    return call { owner ->
        owner.readAuthenticated(LoginType.YWTB, interactive = true, expired = YwtbToken::expired) { site ->
            val token = (site as YwtbLogin).idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
            CasRequest(url, headers(YwtbToken.subject(token)) + (YwtbToken.HEADER to token), json = body)
        }.casText()
    }
}

/** 把统一认证的登录态补新，几分钟内补过就什么都不做。只在用户看得到的页面里调，可能弹短信验证。 */
suspend fun IosCampusSession.refreshWebSso() {
    call { it.prepareBrowserSso() }
}

/** 此刻是不是在校外；判断不出来是 null。[mode] 是设置里的「连接方式」。只探测，不登录。 */
suspend fun IosCampusSession.isOffCampus(mode: String, online: () -> Boolean?): Boolean? =
    call { it.directoryOffCampus(mode, online) }

/** 与换账号互斥地执行；要核对账号的写法用 [IosCampusSession.publishIfCurrent]。 */
fun <T> IosCampusSession.withAccountLock(block: () -> T): T = accounts.withIdentityLock(block)

/** 「官方服务」的图标：先看本机，没有再下载。目录按账号分，删账号时用 [clearIosServiceIcons] 清。 */
class IosServiceIcons(private val session: IosCampusSession) {
    private val directory = iconDirectory(session.accountId)

    /** 取不到返回 null，界面用文字代替。 */
    suspend fun bytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val file = Path(directory, casSha256(url.encodeToByteArray()).toHexString() + ".img")
            read(file) ?: IosPublicHttp.client.campusIcon(url)?.also { data ->
                if (session.isCurrent()) write(file, data)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

    private fun read(file: Path): ByteArray? = try {
        if (!SystemFileSystem.exists(file)) null
        else SystemFileSystem.source(file).buffered().use { it.readByteArray() }.takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        null
    }

    private fun write(file: Path, data: ByteArray) {
        try {
            SystemFileSystem.createDirectories(directory)
            // 学校换图标会留下旧的，攒多了整个清掉重下
            if (SystemFileSystem.list(directory).size >= MAX_ICONS) emptyIcons(directory)
            val part = Path(directory, file.name + ".part")
            SystemFileSystem.sink(part).buffered().use { it.write(data) }
            SystemFileSystem.atomicMove(part, file)
        } catch (_: Exception) {
            // 存不下只是下次重下
        }
    }

    private companion object {
        const val MAX_ICONS = 400
    }
}

private fun iconDirectory(accountId: String) =
    Path(iosCachesDirectory(), "official_service_icons", iosAccountHash(accountId))

private fun emptyIcons(directory: Path) {
    if (!SystemFileSystem.exists(directory)) return
    SystemFileSystem.list(directory).forEach { SystemFileSystem.delete(it, mustExist = false) }
}

/** 删除账号时清掉它的服务图标。 */
suspend fun clearIosServiceIcons(accountId: String) = withContext(Dispatchers.IO) {
    val directory = iconDirectory(accountId)
    emptyIcons(directory)
    SystemFileSystem.delete(directory, mustExist = false)
}
