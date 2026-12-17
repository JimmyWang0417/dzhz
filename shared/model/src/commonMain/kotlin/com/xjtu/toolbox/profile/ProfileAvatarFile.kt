package com.xjtu.toolbox.profile

import com.xjtu.toolbox.platform.base64UrlEncode

private fun avatarAccountKey(accountId: String): String {
    require(accountId.isNotBlank())
    return base64UrlEncode(accountId.encodeToByteArray())
}

/** Different filenames preserve the user's custom choice when the cached school portrait changes. */
fun profileAvatarFileName(accountId: String, custom: Boolean): String =
    if (custom) "avatar-custom-${avatarAccountKey(accountId)}.jpg" else "avatar-school-${avatarAccountKey(accountId)}.jpg"

fun profilePortraitCacheName(accountId: String): String = "profile_portrait_${avatarAccountKey(accountId)}"
