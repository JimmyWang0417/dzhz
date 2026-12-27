package com.xjtu.toolbox.ui.heroart

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import org.jetbrains.compose.resources.painterResource
import xjtutoolbox.shared.designsystem.generated.resources.Res
import xjtutoolbox.shared.designsystem.generated.resources.allDrawableResources

@Composable
actual fun HeroForestBackground(modifier: Modifier) {
    val picture = Res.allDrawableResources["hero_forest"] ?: return
    Image(painterResource(picture), null, modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}
