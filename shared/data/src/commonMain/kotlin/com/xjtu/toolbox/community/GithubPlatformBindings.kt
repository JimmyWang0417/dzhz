package com.xjtu.toolbox.community

/** 各平台 GitHub OAuth 表单请求客户端（JVM 为 OkHttpClient，Ktor 为封装客户端）。 */
expect class GithubAuthClient

/** 发送表单 POST 请求至 GitHub OAuth 端点。 */
internal expect suspend fun GithubAuthClient.githubForm(
    url: String,
    headers: Map<String, String>,
    form: Map<String, String>,
): GithubHttpResponse

/** 各平台共享的 GitHub HTTP 传输层。 */
internal expect val githubTransport: GithubHttpTransport

/** 清理旧版图片缓存的可选钩子（仅 JVM 历史环境存在）。 */
internal expect val clearLegacyGithubImages: ((String) -> Unit)?

/** 各平台共享的 GitHub REST GET 传输层。 */
internal expect val githubRestTransport: GithubRestTransport
