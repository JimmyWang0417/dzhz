package com.xjtu.toolbox.community

// 改编自 JoyinJoester/Etoile（GPL-3.0）的 github/data/GithubOAuthDeviceAuthRepository.kt

import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/** Device flow shared by the OkHttp and Ktor clients. */
class GithubOAuthDeviceAuthRepository(
    private val client: GithubAuthClient,
    clientId: String,
    scopes: Set<String> = DEFAULT_SCOPES,
    private val json: Json = Json { ignoreUnknownKeys = true },
    baseUrl: String = CommunityRepo.LOGIN_URL,
    private val nowEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() }
) : GithubDeviceAuthRepository {
    private val normalizedClientId = clientId.trim()
    private val normalizedScopes = scopes.map(String::trim).filter(String::isNotEmpty).distinct().sorted()
    private val loginBaseUrl = Url(baseUrl)

    init {
        require(loginBaseUrl.protocol == URLProtocol.HTTPS ||
            (loginBaseUrl.protocol == URLProtocol.HTTP && loginBaseUrl.host in LOCAL_TEST_HOSTS))
        require(loginBaseUrl.user == null && loginBaseUrl.password == null)
        require(loginBaseUrl.encodedQuery.isEmpty() && loginBaseUrl.encodedFragment.isEmpty())
    }

    override val isConfigured: Boolean = isValidClientId(normalizedClientId)

    override suspend fun start(): Result<GithubDeviceAuthorization> = withContext(Dispatchers.IO) {
        githubRunCatching {
            if (!isConfigured) throw GithubDeviceFlowNotConfiguredException()
            val response = exchange("device/code", buildMap {
                put("client_id", normalizedClientId)
                if (normalizedScopes.isNotEmpty()) put("scope", normalizedScopes.joinToString(" "))
            })
            json.decodeFromString(DeviceCodeResponse.serializer(), response.body)
                .toDomain(nowEpochMillis(), loginBaseUrl.host)
        }
    }

    override suspend fun poll(deviceCode: String): Result<GithubDevicePollResult> = withContext(Dispatchers.IO) {
        githubRunCatching {
            if (!isConfigured) throw GithubDeviceFlowNotConfiguredException()
            require(deviceCode.length in 20..255 && deviceCode.none(Char::isWhitespace))
            val response = exchange("oauth/access_token", mapOf(
                "client_id" to normalizedClientId,
                "device_code" to deviceCode,
                "grant_type" to DEVICE_GRANT_TYPE,
            ))
            json.decodeFromString(AccessTokenResponse.serializer(), response.body).toDomain(nowEpochMillis())
        }
    }

    private suspend fun exchange(path: String, form: Map<String, String>): GithubHttpResponse {
        val endpoint = loginBaseUrl.toString().trimEnd('/') + "/" + path
        val response = client.githubForm(endpoint, mapOf(
            "Accept" to "application/json",
            "User-Agent" to "XJTUToolbox-Community",
        ), form)
        if (response.status !in 200..299) throw githubApiExceptionOf(response)
        return response
    }

    @Serializable
    private data class DeviceCodeResponse(
        @SerialName("device_code") val deviceCode: String,
        @SerialName("user_code") val userCode: String,
        @SerialName("verification_uri") val verificationUri: String,
        @SerialName("expires_in") val expiresIn: Int,
        val interval: Int = MINIMUM_INTERVAL_SECONDS
    ) {
        fun toDomain(nowEpochMillis: Long, expectedHost: String): GithubDeviceAuthorization {
            val verificationUrl = runCatching { Url(verificationUri) }.getOrNull()
            if (
                deviceCode.length !in 20..255 ||
                deviceCode.any(Char::isWhitespace) ||
                userCode.length !in 4..32 ||
                userCode.any(Char::isWhitespace) ||
                !verificationUri.startsWith("https://", ignoreCase = true) || verificationUrl == null ||
                verificationUrl.protocol != URLProtocol.HTTPS || verificationUrl.port != 443 ||
                verificationUrl.user != null || verificationUrl.password != null ||
                verificationUri.any { it.isWhitespace() || it.isISOControl() || it == '\\' } ||
                !isTrustedVerificationHost(verificationUrl.host.lowercase(), expectedHost.lowercase()) ||
                expiresIn !in 60..86_400 ||
                interval !in 1..300
            ) {
                throw GithubDeviceFlowProtocolException("invalid_device_response")
            }
            return GithubDeviceAuthorization(
                deviceCode = deviceCode,
                userCode = userCode,
                verificationUri = verificationUrl.toString(),
                expiresAtEpochMillis = nowEpochMillis + expiresIn * 1_000L,
                intervalSeconds = interval.coerceAtLeast(MINIMUM_INTERVAL_SECONDS)
            )
        }
    }

    @Serializable
    private data class AccessTokenResponse(
        @SerialName("access_token") val accessToken: String? = null,
        @SerialName("token_type") val tokenType: String? = null,
        val scope: String? = null,
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long? = null,
        @SerialName("refresh_token_expires_in") val refreshExpiresIn: Long? = null,
        val error: String? = null
    ) {
        fun toDomain(now: Long): GithubDevicePollResult {
            if (!accessToken.isNullOrBlank()) {
                val normalizedTokenType = tokenType
                    ?.takeIf { it.equals("bearer", ignoreCase = true) }
                    ?: throw GithubDeviceFlowProtocolException("invalid_token_type")
                return GithubDevicePollResult.Authorized(
                    GithubDeviceAccessToken(
                        accessToken = accessToken,
                        tokenType = normalizedTokenType,
                        refreshToken = validateGithubRefreshToken(refreshToken),
                        expiresAtEpochMillis = githubTokenExpiry(now, expiresIn),
                        refreshExpiresAtEpochMillis = githubTokenExpiry(now, refreshExpiresIn),
                        scopes = scope.orEmpty()
                            .split(',', ' ')
                            .map(String::trim)
                            .filter(String::isNotEmpty)
                            .toSet()
                    )
                )
            }
            return when (error) {
                "authorization_pending" -> GithubDevicePollResult.Pending
                "slow_down" -> GithubDevicePollResult.SlowDown
                "expired_token" -> GithubDevicePollResult.Expired
                "access_denied" -> GithubDevicePollResult.Denied
                else -> throw GithubDeviceFlowProtocolException(error ?: "invalid_token_response")
            }
        }
    }

    private companion object {
        const val DEVICE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
        const val MINIMUM_INTERVAL_SECONDS = 5
        // GitHub App 不看 scope，权限由 App 设置决定
        val DEFAULT_SCOPES = emptySet<String>()
        val LOCAL_TEST_HOSTS = setOf("localhost", "127.0.0.1")

        /**
         * MockWebServer may expose either loopback spelling depending on the
         * JDK/network stack. Treat those two spellings as the same host only
         * for local test endpoints; production OAuth hosts still require an
         * exact match with the configured GitHub login host.
         */
        fun isTrustedVerificationHost(actual: String, expected: String): Boolean =
            actual == expected || (actual in LOCAL_TEST_HOSTS && expected in LOCAL_TEST_HOSTS)

        fun isValidClientId(value: String): Boolean =
            value.length in 10..255 && value.none { it.isWhitespace() || it.isISOControl() }
    }
}
