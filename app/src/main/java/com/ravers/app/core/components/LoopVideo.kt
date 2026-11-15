package com.ravers.app.core.components

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.annotation.RawRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.ravers.app.core.theme.Rv
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.ravers.app.core.theme.LocalReducedMotion

/**
 * A silent, endlessly looping clip from res/raw, cropped to fill its box (centre crop).
 * [poster] (an [AppImages] name) shows until the first frame is drawn, and is all that shows
 * under reduced motion. Playback pauses when the app goes to the background.
 *
 * The "forward, then backward" effect is baked into the file (the clip followed by its reverse),
 * so a plain loop plays it back and forth seamlessly with the platform player.
 */
@Composable
fun LoopVideo(@RawRes video: Int, poster: String, modifier: Modifier = Modifier, contentDescription: String? = null) {
    val reduced = LocalReducedMotion.current
    var firstFrame by remember(video) { mutableStateOf(false) }
    Box(modifier) {
        RvImage(poster, Modifier.fillMaxSize(), contentDescription = contentDescription)
        if (!reduced) {
            val context = LocalContext.current
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            val player = remember(video) { MediaPlayer() }
            DisposableEffect(player, lifecycle) {
                val observer = LifecycleEventObserver { _, event ->
                    runCatching {
                        when (event) {
                            Lifecycle.Event.ON_STOP -> if (player.isPlaying) player.pause()
                            Lifecycle.Event.ON_START -> if (firstFrame) player.start()
                            else -> Unit
                        }
                    }
                }
                lifecycle.addObserver(observer)
                onDispose {
                    lifecycle.removeObserver(observer)
                    runCatching { player.release() }
                }
            }
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                runCatching {
                                    player.reset()
                                    player.setDataSource(context, Uri.parse("android.resource://${context.packageName}/$video"))
                                    player.setSurface(Surface(st))
                                    player.isLooping = true
                                    player.setVolume(0f, 0f)
                                    player.setOnVideoSizeChangedListener { _, vw, vh -> centerCrop(this@apply, vw, vh) }
                                    player.setOnInfoListener { _, what, _ ->
                                        if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) firstFrame = true
                                        false
                                    }
                                    player.setOnPreparedListener { it.start() }
                                    player.prepareAsync()
                                }
                            }

                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                centerCrop(this@apply, player.videoWidth, player.videoHeight)
                            }

                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                runCatching { player.setSurface(null) }
                                return true
                            }

                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                        }
                    }
                },
                // Hidden until the first frame, so the poster never flashes to black.
                modifier = Modifier.fillMaxSize().alpha(if (firstFrame) 1f else 0f),
            )
        }
        // Feather every edge into the page background so the clip has no visible frame.
        Box(Modifier.fillMaxSize().drawWithContent {
            val edge = Rv.Background
            val fx = size.width * 0.14f
            val fy = size.height * 0.16f
            drawRect(Brush.verticalGradient(listOf(edge, Color.Transparent), endY = fy))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, edge), startY = size.height - fy, endY = size.height))
            drawRect(Brush.horizontalGradient(listOf(edge, Color.Transparent), endX = fx))
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, edge), startX = size.width - fx, endX = size.width))
        })
    }
}

/** Scales the texture so the video covers the view without distortion, cropping the overflow evenly. */
private fun centerCrop(view: TextureView, videoW: Int, videoH: Int) {
    if (videoW <= 0 || videoH <= 0 || view.width == 0 || view.height == 0) return
    val vw = view.width.toFloat()
    val vh = view.height.toFloat()
    val scale = maxOf(vw / videoW, vh / videoH)
    // TextureView stretches the video to the view first; undo that, then apply the cover scale.
    val sx = videoW * scale / vw
    val sy = videoH * scale / vh
    view.setTransform(Matrix().apply { setScale(sx, sy, vw / 2f, vh / 2f) })
}
