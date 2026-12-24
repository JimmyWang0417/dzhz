package com.xjtu.toolbox.community

expect class GithubAuthClient

internal expect suspend fun GithubAuthClient.githubForm(
    url: String,
    headers: Map<String, String>,
    form: Map<String, String>,
): GithubHttpResponse

internal expect val githubTransport: GithubHttpTransport

internal expect val githubRestTransport: GithubRestTransport

internal expect val clearLegacyGithubImages: ((String) -> Unit)?
