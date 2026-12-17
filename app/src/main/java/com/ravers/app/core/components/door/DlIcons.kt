package com.ravers.app.core.components.door

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Doorlight stroke icons (24 grid, 1.75 stroke), drawn from the canvas's icon paths. */
object DlIcons {
    private fun stroke(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEach { d ->
                addPath(
                    pathData = addPathNodes(d),
                    fill = null,
                    stroke = SolidColor(Color.White),
                    strokeLineWidth = 1.75f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()


    val map: Map<String, ImageVector> by lazy {
        mapOf(
            "dl.vault" to stroke("vault", "M5.5 9h13a2.5 2.5 0 0 1 2.5 2.5v6a2.5 2.5 0 0 1-2.5 2.5h-13A2.5 2.5 0 0 1 3 17.5v-6A2.5 2.5 0 0 1 5.5 9z", "M5.5 6.5h13", "M8 4h8"),
            "dl.bag" to stroke("bag", "M5 8h14l-1 12H6L5 8z", "M9 8V6a3 3 0 0 1 6 0v2"),
            "dl.ticket" to stroke("ticket", "M3 8a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v2a2 2 0 0 0 0 4v2a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-2a2 2 0 0 0 0-4V8z", "M14 7v1.5M14 11.2v1.6M14 15.5V17"),
            "dl.people" to stroke("people", "M6 9a3 3 0 1 0 6 0a3 3 0 1 0-6 0", "M3 19c.6-3 3-4.5 6-4.5s5.4 1.5 6 4.5", "M14.7 8a2.3 2.3 0 1 0 4.6 0a2.3 2.3 0 1 0-4.6 0", "M17 13.5c2.2 0 3.7 1.2 4.2 3.5"),
            "dl.person" to stroke("person", "M8.5 8.5a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0", "M5 20c.8-3.6 3.6-5.5 7-5.5s6.2 1.9 7 5.5"),
            "dl.qr" to stroke("qr", "M4 4h6v6H4z", "M14 4h6v6h-6z", "M4 14h6v6H4z", "M14 14h2v2h-2z", "M18 14h2", "M14 18h2", "M18 18h2v2"),
            "dl.ghost" to stroke("ghost", "M3 3l18 18", "M10.5 6.2A9 9 0 0 1 21 12a9 9 0 0 1-2.2 3", "M6.3 7.8A9.5 9.5 0 0 0 3 12c1.5 3.5 5 6 9 6 1.4 0 2.7-.3 3.9-.8"),
        )
    }
}
