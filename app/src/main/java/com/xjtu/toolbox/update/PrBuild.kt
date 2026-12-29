package com.xjtu.toolbox.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.prwatch.GithubPrSource
import com.xjtu.toolbox.prwatch.InstalledPr
import com.xjtu.toolbox.prwatch.PrPackage
import com.xjtu.toolbox.prwatch.PrSource
import com.xjtu.toolbox.prwatch.PrState
import com.xjtu.toolbox.prwatch.PullRequest
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * PR 测试包「岱宗盒子 PR」在安卓上的部分（#1128、#1092）：认出装着哪个、把 GitHub 上的包交给更新弹窗。
 * 查 PR、CI 和核对来源在公共层的 [GithubPrSource]。
 *
 * 放在 `:app`：读 `BuildConfig`、问系统装了什么、调安装器，都只有安卓有。
 */
object PrBuild {
    const val PACKAGE = "com.xjtu.toolbox.pr"

    /** 本应用自己就是 PR 测试包时的身份，构建时写入；其余的包为 null。 */
    val current: InstalledPr? = InstalledPr(BuildConfig.PR_NUMBER, BuildConfig.PR_HEAD_SHA, BuildConfig.PR_RUN_NUMBER)
        .takeIf { it.number > 0 }

    private val source: PrSource by lazy { GithubPrSource(SecureGithubSession.get()::get) }

    /** 本机装着的 PR 测试包。 */
    fun installed(context: Context): InstalledPr? = current ?: InstalledPr.fromVersionName(
        runCatching { context.packageManager.getPackageInfo(PACKAGE, 0).versionName }.getOrNull(),
    )

    fun label(number: Int, sha: String): String = "PR #$number-${sha.take(InstalledPr.SHORT_SHA)}"

    /** 查某个 PR 的结果：[update] 为 null 表示没有比 [installed] 更新的包。 */
    class Lookup(val state: PrState, val update: AppUpdateInfo?)

    suspend fun lookup(number: Int, installed: InstalledPr?): Lookup {
        val pull = source.pull(number)
        val latest = source.latestBuild(pull)?.takeIf { !it.expired && it.replaces(installed) }
        return Lookup(pull.state, latest?.let { toUpdateInfo(pull, it) })
    }

    fun toUpdateInfo(pull: PullRequest, build: PrPackage): AppUpdateInfo = AppUpdateInfo(
        version = label(build.prNumber, build.headSha),
        notes = pull.title,
        downloadUrl = build.downloadUrl,
        releaseUrl = build.browserUrl,
        channel = AppUpdater.CHANNEL_GITHUB,
        isPreview = true,
        sha256 = build.sha256,
        publishedAtMillis = runCatching { java.time.Instant.parse(build.createdAt).toEpochMilli() }.getOrDefault(0),
        prNumber = build.prNumber,
    )

    /** 用系统浏览器（或 GitHub 应用）打开。 */
    fun open(context: Context, url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { com.xjtu.toolbox.platform.showBriefMessage(AppStrings.current.updateNoBrowserApp) }
    }
}
