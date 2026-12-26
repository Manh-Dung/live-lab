package com.livelab.app.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.track.LocalVideoTrack

@Composable
fun VideoPreview(
    room: Room?,
    videoTrack: LocalVideoTrack?,
    mirror: Boolean,
    modifier: Modifier = Modifier,
) {
    var rendererRef by remember { mutableStateOf<TextureViewRenderer?>(null) }

    DisposableEffect(room, videoTrack, rendererRef) {
        val renderer = rendererRef
        if (room != null && renderer != null) {
            room.initVideoRenderer(renderer)
            videoTrack?.addRenderer(renderer)
        }
        onDispose {
            if (renderer != null && room != null) {
                try {
                    videoTrack?.removeRenderer(renderer)
                } finally {
                    renderer.release()
                }
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            TextureViewRenderer(context).also { view ->
                view.setMirror(mirror)
                rendererRef = view
            }
        },
        update = { view ->
            view.setMirror(mirror)
        },
    )
}
