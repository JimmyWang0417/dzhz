package com.xjtu.toolbox.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import io.github.dzhz.ui.theme.dominantColor
import com.xjtu.toolbox.settings.HomeLayoutRevision
import com.xjtu.toolbox.settings.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.io.encoding.Base64

@Composable
internal fun rememberHomeWallpaperSeed(enabled: Boolean): Color? {
    if (!enabled) return null
    val settings = remember { SettingsStore() }
    val image = remember(HomeLayoutRevision.current) {
        if (settings.colorFromHomeWallpaper && settings.homeBackground == "image") settings.homeWallpaperImage else ""
    }
    var seed by remember(image) { mutableStateOf<Color?>(null) }
    LaunchedEffect(image) {
        if (image.isEmpty()) return@LaunchedEffect
        seed = withContext(Dispatchers.Default) { runCatching { wallpaperSeed(image) }.getOrNull() }
    }
    return seed
}

private fun wallpaperSeed(image: String): Color? {
    val bytes = Base64.Default.decode(image)
    val size = decodeImageSize(bytes) ?: return null
    return decodeImage(bytes, size, maxDim = 96)?.dominantColor()
}
