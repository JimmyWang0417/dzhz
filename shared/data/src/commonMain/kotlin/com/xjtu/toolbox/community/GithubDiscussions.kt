package com.xjtu.toolbox.community

import kotlinx.coroutines.*

/** 社区的 GraphQL 请求与响应由 [GraphQlGithubDiscussionsRepository] 统一处理。 */
class HttpGithubDiscussionsRepository internal constructor(
    transport: GithubHttpTransport,
    token: () -> String?,
    onUnauthorized: () -> Unit = {},
    endpoint: String = CommunityRepo.GRAPHQL_URL,
) : GithubDiscussionsRepository by GraphQlGithubDiscussionsRepository(
    token = token,
    transport = transport,
    onUnauthorized = onUnauthorized,
    endpoint = endpoint,
    dispatcher = Dispatchers.IO,
) {
    constructor(
        token: () -> String?,
        onUnauthorized: () -> Unit = {},
        endpoint: String = CommunityRepo.GRAPHQL_URL,
    ) : this(githubTransport, token, onUnauthorized, endpoint)
}
