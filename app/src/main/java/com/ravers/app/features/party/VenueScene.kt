package com.ravers.app.features.party

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.PartyJson
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.checkout.withPassGst
import org.json.JSONObject

/**
 * SPIKE (throwaway look test): the venue as one three.js scene, bundled in assets/venue (source in
 * /venue3d). The overview is the map; tapping a zone flies the camera to where that ticket stands.
 * The scene reports the zone it is showing through `RaversBridge.onZone` ("" = whole venue).
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
internal fun VenueScene(
    plan: VenuePlan,
    offers: Map<String, Pass>,
    left: Map<String, Int?>,
    selectedZoneId: String?,
    heldZoneId: String?,
    onSelect: (String) -> Unit,
    theme: String? = null,
) {
    val context = LocalContext.current
    val currentOnSelect by rememberUpdatedState(onSelect)
    // The zone the scene last reported, so echoing it back doesn't restart the camera flight.
    val state = remember { object { var ready = false; var shown: String? = null } }
    val main = remember { Handler(Looper.getMainLooper()) }

    val planJson = remember(plan) { PartyJson.encodeToString(VenuePlan.serializer(), plan) }
    val offersJson = remember(offers, left) {
        JSONObject().apply {
            plan.zones.forEach { z ->
                val o = offers[z.id] ?: return@forEach
                put(z.id, JSONObject().put("price", Fmt.rupees(withPassGst(o.price))).put("left", left[z.id] ?: JSONObject.NULL))
            }
        }.toString()
    }

    val cur by rememberUpdatedState(Triple(planJson, offersJson, heldZoneId))
    val curTheme by rememberUpdatedState(theme)
    val curSelected by rememberUpdatedState(selectedZoneId)

    val web = remember {
        WebView(context).apply {
            // Fill the Compose box. With the default wrap-content height the page sees a 0 px viewport,
            // so the canvas (height: 100%) is 0 px tall and nothing shows.
            layoutParams = android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(android.graphics.Color.BLACK)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            settings.mediaPlaybackRequiresUserGesture = true
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            // Sideways drags and pinches belong to the scene; a vertical swipe still scrolls the page.
            var downX = 0f
            var downY = 0f
            val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
                    MotionEvent.ACTION_POINTER_DOWN -> v.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_MOVE -> {
                        val dx = kotlin.math.abs(e.x - downX)
                        val dy = kotlin.math.abs(e.y - downY)
                        if (dx > slop && dx > dy) v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                false
            }
            webViewClient = WebViewClient()
        }
    }

    fun js(code: String) = web.evaluateJavascript(code, null)
    fun q(s: String?) = if (s == null) "null" else JSONObject.quote(s)

    DisposableEffect(web) {
        web.addJavascriptInterface(
            object {
                @JavascriptInterface fun onReady() = main.post {
                    state.ready = true
                    state.shown = curSelected ?: ""
                    js("RaversVenue.load(${q(cur.first)}, ${q(cur.second)}, ${q(cur.third)}, ${q(curSelected)}, ${q(curTheme)})")
                }
                @JavascriptInterface fun onZone(id: String) = main.post {
                    state.shown = id
                    currentOnSelect(id)
                }
            },
            "RaversBridge",
        )
        web.loadUrl("file:///android_asset/venue/index.html")
        onDispose { web.destroy() }
    }

    // Plan or prices changed (e.g. the editor): rebuild the room.
    LaunchedEffect(planJson, offersJson, heldZoneId, theme) {
        if (state.ready) js("RaversVenue.load(${q(planJson)}, ${q(offersJson)}, ${q(heldZoneId)}, ${q(state.shown)}, ${q(theme)})")
    }
    // A zone picked outside the scene (the facts' chips, a booking): fly there.
    LaunchedEffect(selectedZoneId) {
        val want = selectedZoneId ?: ""
        if (state.ready && want != state.shown) {
            state.shown = want
            js("RaversVenue.select(${q(want)})")
        }
    }

    // An image frame on the page (2b): radius 24, Hairline 12 ring.
    val shape = RvRadius.shapeCard
    AndroidView(
        factory = { web },
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.86f)
            .clip(shape)
            .border(1.dp, Rv.Hairline12, shape)
            .semantics { contentDescription = "3D venue. Tap a zone to see the stage from there." },
    )
}

/**
 * SPIKE: the scene's theme for a party, as JSON (`{"id": ..., "title": ..., "artists": [...]}`). Only VOID
 * FREQUENCY has one for now; organizers will pick and tune this in the editor.
 */
internal fun venueThemeFor(event: com.ravers.app.core.model.Event): String? =
    venueThemeFor(event.id, event.name, event.lineup.map { it.artist })

/** The same, from the party editor's draft (id, name, lineup artists). */
internal fun venueThemeFor(id: String, name: String, artists: List<String>): String? = when (id) {
    "evt-void-frequency" -> org.json.JSONObject()
        .put("id", "void")
        .put("title", name.ifBlank { "VOID FREQUENCY" })
        .put("artists", org.json.JSONArray(artists.filter { it.isNotBlank() && " b2b " !in it.lowercase() }.map { it.uppercase() }.distinct()))
        .toString()
    else -> null
}
