package com.ravers.app.app

import android.net.Uri
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView

/** Plays the logo intro once per process; survives rotation/recreation and background returns. */
object IntroGate {
    @Volatile private var shown = false

    @Synchronized fun shouldShow(): Boolean {
        if (shown) return false
        shown = true
        return true
    }

    internal fun resetForTest() { shown = false }
}

private const val FADE_MS = 300

/** Full-screen muted intro video on black; completion, error or tap fades out, then [onDone]. */
@Composable
fun IntroVideo(onDone: () -> Unit) {
    var finishing by remember { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (finishing) 0f else 1f, tween(FADE_MS), label = "introFade")

    LaunchedEffect(finishing) {
        if (finishing) {
            kotlinx.coroutines.delay(FADE_MS.toLong())
            onDone()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .alpha(alpha)
            .background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { finishing = true },
        contentAlignment = Alignment.Center,
    ) {
        // VideoView letterboxes to the video's aspect ratio, so it is never stretched.
        AndroidView(
            factory = { ctx ->
                val video = VideoView(ctx).apply {
                    setVideoURI(Uri.parse("android.resource://${ctx.packageName}/raw/ravers_intro"))
                    setOnPreparedListener { it.setVolume(0f, 0f); start() }
                    setOnCompletionListener { finishing = true }
                    setOnErrorListener { _, _, _ -> onDone(); true }
                }
                // Centre the aspect-fitted video (VideoView shrinks itself to the video's ratio).
                FrameLayout(ctx).apply {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
                }
            },
            onRelease = { (it.getChildAt(0) as? VideoView)?.stopPlayback() },
            modifier = Modifier.fillMaxSize(),
        )
    }
}
