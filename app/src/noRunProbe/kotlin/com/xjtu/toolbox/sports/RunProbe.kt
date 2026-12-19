package com.xjtu.toolbox.sports

import android.webkit.WebView

internal fun runProbe(current: () -> Boolean): ((WebView) -> (() -> Unit))? = null
