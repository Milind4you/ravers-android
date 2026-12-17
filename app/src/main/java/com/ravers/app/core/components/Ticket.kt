package com.ravers.app.core.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import com.ravers.app.core.theme.RvType
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace

/** Rounded card with two semicircle notches cut where the perforation runs. */
class TicketShape(private val cornerRadius: Dp, private val notchRadius: Dp, private val notchFraction: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { cornerRadius.toPx() }
        val n = with(density) { notchRadius.toPx() }
        val y = size.height * notchFraction
        val card = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), r, r)) }
        val notches = Path().apply {
            addOval(Rect(Offset(0f, y), n))
            addOval(Rect(Offset(size.width, y), n))
        }
        return Outline.Generic(Path.combine(PathOperation.Difference, card, notches))
    }
}

/**
 * A dark ticket stub: [top] (event, tier) above a dashed perforation, [bottom] (code, QR action) below.
 * [splitFraction] is where the perforation sits as a fraction of the height. Surface 1 with a 10% ring;
 * [accent] is ignored (2a has no coloured stripes). New pass UI should use [RvPassTicketCard] / [RvDoorTicket].
 */
@Composable
fun TicketStub(
    modifier: Modifier = Modifier,
    splitFraction: Float = 0.68f,
    @Suppress("UNUSED_PARAMETER") accent: Color = Rv.Red,
    top: @Composable ColumnScope.() -> Unit,
    bottom: @Composable ColumnScope.() -> Unit,
) {
    val shape = remember(splitFraction) { TicketShape(RvRadius.m, 11.dp, splitFraction) }
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Rv.Surface1)
            .border(1.dp, Rv.Hairline10, shape)
            .drawBehind {
                // Perforation.
                val y = size.height * splitFraction
                val inset = 18.dp.toPx()
                drawLine(
                    Rv.BorderStrong,
                    Offset(inset, y),
                    Offset(size.width - inset, y),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
                )
            },
    ) {
        Column(Modifier.fillMaxWidth().padding(start = RvSpace.xl, end = RvSpace.l, top = RvSpace.l, bottom = RvSpace.l), content = top)
        Box(Modifier.height(1.dp))
        Column(Modifier.fillMaxWidth().padding(start = RvSpace.xl, end = RvSpace.l, top = RvSpace.m, bottom = RvSpace.m), content = bottom)
    }
}

/**
 * QR code for [content] (ZXing, error correction M), black on bone, pixel-crisp, with a 4-module
 * quiet zone, on a bone card (radius 16, 16 padding). Keep [size] ≥ 280dp for door scans.
 */
@Composable
fun QrImage(content: String, modifier: Modifier = Modifier, size: Dp = 220.dp, contentDescription: String = "Entry QR code") {
    val bitmap = remember(content) { qrBitmap(content) }
    Box(modifier.clip(RvRadius.shapeControl).background(Rv.Bone).padding(RvSpace.l)) {
        Image(bitmap.asImageBitmap(), contentDescription, Modifier.size(size), filterQuality = FilterQuality.None)
    }
}

/** Bare QR square (no card), black on bone with a 4-module quiet zone, filling [modifier]'s width. */
@Composable
fun QrSquare(content: String, modifier: Modifier = Modifier, contentDescription: String = "Entry QR code") {
    val bitmap = remember(content) { qrBitmap(content) }
    Image(
        bitmap.asImageBitmap(),
        contentDescription,
        modifier.fillMaxWidth().aspectRatio(1f),
        filterQuality = FilterQuality.None,
        contentScale = ContentScale.FillBounds,
    )
}

/**
 * QR block (2a): bone fill, radius 16, 16 padding, the QR square (≥280dp wide), then
 * [admitsLabel] in Display M ("Admits 3", shown uppercase) and [passId] in Mono Caption Ink 2.
 * Call [ScanBoost] on the screen that shows it (max brightness, screen kept on). Render it from the
 * stored pass so it works offline.
 */
@Composable
fun RvQrBlock(
    content: String,
    modifier: Modifier = Modifier,
    admitsLabel: String? = null,
    passId: String? = null,
    contentDescription: String = "Entry QR code",
) {
    Column(
        modifier
            .widthIn(min = 280.dp + RvSpace.l * 2)
            .clip(RvRadius.shapeControl)
            .background(Rv.Bone)
            .padding(RvSpace.l),
    ) {
        QrSquare(content, contentDescription = contentDescription)
        if (admitsLabel != null || passId != null) {
            Row(Modifier.fillMaxWidth().padding(top = RvSpace.m), verticalAlignment = Alignment.Bottom) {
                admitsLabel?.let { Text(it.uppercase(), style = RvType.ticketAdmits, color = Rv.Ink, modifier = Modifier.weight(1f)) }
                    ?: Spacer(Modifier.weight(1f))
                passId?.let { Text(it, style = RvType.codeS, color = Rv.Ink2) }
            }
        }
    }
}

/** QR bitmap: black modules on bone with a 4-module quiet zone. */
fun qrBitmap(text: String, quietZone: Int = 4): Bitmap {
    val matrix = QRCodeWriter().encode(
        text, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to quietZone),
    )
    val w = matrix.width
    val h = matrix.height
    val bone = android.graphics.Color.rgb(0xF5, 0xF2, 0xEA)
    val pixels = IntArray(w * h) { i -> if (matrix.get(i % w, i / w)) android.graphics.Color.BLACK else bone }
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
}
