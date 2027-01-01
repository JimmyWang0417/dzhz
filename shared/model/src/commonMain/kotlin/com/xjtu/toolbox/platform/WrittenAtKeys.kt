package com.xjtu.toolbox.platform

/** 各端 `KeyValueStore` 边车写入时间戳共享后缀与排除名单（排除元数据及凭据/会话库）。 */
internal const val WRITTEN_AT_SUFFIX = "#written_at"

private val WRITTEN_AT_EXCLUDED_STORES = setOf(
    "webdav_credentials",
    "webdav_sync",
    "data_cache_meta",
    "serve",
    "serve_schedule",
    "cas_gate",
    "agent_config_fallback",
    "archive_written_at",
    "xjtu_credentials",
    "xjtu_accounts",
    "xjtu_cookies",
    "github_community",
)

private val WRITTEN_AT_EXCLUDED_PREFIXES = listOf(
    "agent_config_secure",
    "cookies_",
    "sites_",
    "plugin_sec_",
    "plugin_kv_",
    "plugin_widget_",
    "home_care",
)

internal fun isWrittenAtExcludedStore(name: String): Boolean =
    name in WRITTEN_AT_EXCLUDED_STORES || WRITTEN_AT_EXCLUDED_PREFIXES.any { name.startsWith(it) }
