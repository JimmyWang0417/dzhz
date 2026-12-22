package com.xjtu.toolbox.agent

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.nav.DeepLinkRouter
import kotlinx.coroutines.launch

@Composable
internal fun rememberAgentDropTarget(): Modifier {
    val activity = LocalActivity.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val target = remember(activity, context, scope) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val drop = event.toAndroidDragEvent()
                val clip = drop.clipData ?: return false
                val items = (0 until clip.itemCount).map { clip.getItemAt(it) }
                val data = DeepLinkRouter.sharedTarget(items.mapNotNull { it.text?.toString() },
                    items.mapNotNull { it.uri?.toString() }) ?: return false
                val permission = activity?.requestDragAndDropPermissions(drop)
                val owner = AndroidShareOwner()
                scope.launch {
                    val material = owner.importMaterial(context, data.prompt.orEmpty(), data.imageUris, null)
                    if (material?.unsupported == true) com.xjtu.toolbox.platform.showBriefMessage("部分内容暂不支持，请分享文字、链接或图片")
                }.invokeOnCompletion { permission?.release() }
                return true
            }
        }
    }
    return Modifier.dragAndDropTarget(
        shouldStartDragAndDrop = { event -> event.toAndroidDragEvent().clipDescription?.let {
            it.hasMimeType("text/*") || it.hasMimeType("image/*")
        } == true },
        target = target,
    )
}
