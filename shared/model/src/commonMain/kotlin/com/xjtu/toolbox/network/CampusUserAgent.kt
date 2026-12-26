package com.xjtu.toolbox.network

/**
 * 统一认证和校内请求的默认 UA，写死，不随系统 WebView 或 OkHttp 版本变化。
 *
 * 统一认证的登录态（TGC）绑定提交密码时的 UA，换 UA 访问就被当成没登录；两种 UA 轮流提交密码会互相
 * 挤掉登录态。所以 OkHttp 和内置浏览器的认证链都用这一串。改它会让每个用户重新提交一次密码（可能还要短信验证）。
 * Android 内置浏览器只在教务普通页切桌面 UA，认证跳转恢复本值。扫码登录另加 [SUPERAPP_UA_SUFFIX]。
 */
const val APP_UA =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

/** 统一认证的扫码接口只认 UA 以它结尾的客户端（学校官方 App 的标识）；扫码接口不校验 TGC 绑定的 UA。 */
const val SUPERAPP_UA_SUFFIX = " SuperApp"
