package com.xjtu.toolbox.platform

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.ui.l10n.CommonStrings

@Composable
actual fun rememberShareLink(): (title: String, url: String) -> Unit {
    val context = LocalContext.current
    val strings = CommonStrings.current
    return remember(context, strings) {
        { title, url ->
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, title)
                .putExtra(Intent.EXTRA_TEXT, shareLinkText(title, url))
            context.startActivity(Intent.createChooser(send, strings.shareTo))
        }
    }
}
