package com.xjtu.toolbox.campusmap

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.core.net.createToolboxClient
import com.xjtu.toolbox.ui.components.MapTileLoader
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

private const val TILE_USER_AGENT = "XJTUToolbox/3.0 (https://github.com/xjtu-dzhz/dzhz)"
private const val TILE_TIMEOUT_MS = 5_000L

private val anonymousTileClient by lazy { createToolboxClient() }

/**
 * Anonymous WGS-84 raster tile loader (no campus cookies).
 * Light mode uses CARTO Voyager with OSM standard tiles as fallback; dark mode uses CARTO Dark Matter.
 */
@Composable
fun rememberCampusTileLoader(): MapTileLoader = remember {
    MapTileLoader { z, x, y, dark ->
        val urls = if (dark) {
            listOf("https://basemaps.cartocdn.com/rastertiles/dark_all/$z/$x/$y.png")
        } else {
            listOf(
                "https://basemaps.cartocdn.com/rastertiles/voyager/$z/$x/$y.png",
                "https://tile.openstreetmap.org/$z/$x/$y.png",
            )
        }
        for (url in urls) {
            try {
                val bytes = withTimeoutOrNull(TILE_TIMEOUT_MS) {
                    val response = anonymousTileClient.get(url) {
                        header(HttpHeaders.UserAgent, TILE_USER_AGENT)
                    }
                    if (response.status.isSuccess()) response.readRawBytes().takeIf { it.isNotEmpty() } else null
                }
                if (bytes != null) return@MapTileLoader bytes
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Ignore transient network errors and try fallback or offline base map.
            }
        }
        null
    }
}
