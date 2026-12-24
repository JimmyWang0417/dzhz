package com.xjtu.toolbox.ui.glass.coui

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast

/** COUI 的 AGSL / Mesh 特效只在 Android 15 起开启。 */
@get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.VANILLA_ICE_CREAM)
actual val couiEffectsSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
