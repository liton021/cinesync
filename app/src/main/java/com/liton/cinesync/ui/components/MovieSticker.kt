package com.liton.cinesync.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import com.liton.cinesync.ui.theme.*

/** Tiny hand-drawn popcorn characters, shared by the picker and the bubble. */
@Composable
internal fun MovieSticker(mood: String) {
    Canvas(Modifier.size(74.dp)) {
        val butter = Color(0xffffe392)
        val red = Color(0xffe84460)
        val tear = Color(0xff68cfff)
        val smile = Stroke(3.2f, cap = StrokeCap.Round)
        scale(size.minDimension / 96f, pivot = Offset.Zero) {
            rotate(if (mood == "cry" || mood == "heartbreak") 8f else -7f, Offset(48f, 48f)) {
                fun heart(cx: Float, cy: Float, color: Color) {
                    drawPath(Path().apply {
                        moveTo(cx, cy + 9f)
                        cubicTo(cx - 17f, cy - 1f, cx - 6f, cy - 13f, cx, cy - 5f)
                        cubicTo(cx + 6f, cy - 13f, cx + 17f, cy - 1f, cx, cy + 9f)
                    }, color)
                }
                val kernels = listOf(Offset(27f, 32f), Offset(39f, 22f), Offset(54f, 23f), Offset(69f, 31f),
                    Offset(40f, 35f), Offset(57f, 37f))
                kernels.forEach { drawCircle(TextPrimary, 14f, it) }
                kernels.forEach { drawCircle(butter, 11f, it); drawCircle(TextPrimary, 3.8f, it - Offset(3f, 4f)) }
                val carton = Path().apply { moveTo(15f, 37f); lineTo(81f, 37f); lineTo(72f, 84f); lineTo(24f, 84f); close() }
                drawPath(carton, TextPrimary, style = Stroke(6f))
                drawPath(carton, red)
                for (x in listOf(26f, 48f, 70f)) drawLine(TextPrimary, Offset(x, 36f), Offset(48f + (x - 48f) * .71f, 84f), 9f)
                drawRoundRect(TextPrimary, Offset(12f, 33f), Size(72f, 10f), CornerRadius(5f))
                drawRoundRect(InkCard, Offset(18f, 43f), Size(60f, 32f), CornerRadius(15f))
                for (x in listOf(34f, 62f)) when (mood) {
                    "love" -> heart(x, 55f, Coral)
                    "laugh", "cry" -> {
                        drawArc(TextPrimary, 200f, 140f, false, Offset(x - 6f, 51f), Size(12f, 10f), style = smile)
                        if (mood == "cry") drawLine(tear, Offset(x, 57f), Offset(x - 2f, 73f), 5f, StrokeCap.Round)
                    }
                    else -> { drawCircle(TextPrimary, if (mood == "wow") 6f else 4f, Offset(x, 55f)); drawCircle(Ink, 2f, Offset(x + 1f, 56f)) }
                }
                when (mood) {
                    "wow", "laugh" -> drawOval(Coral, Offset(42f, 59f), Size(12f, 11f))
                    "cry", "heartbreak" -> drawArc(Coral, 200f, 140f, false, Offset(41f, 63f), Size(14f, 10f), style = smile)
                    else -> drawArc(Coral, 20f, 140f, false, Offset(41f, 58f), Size(14f, 10f), style = smile)
                }
                if (mood == "heartbreak") {
                    heart(76f, 14f, red)
                    drawLine(TextPrimary, Offset(77f, 7f), Offset(73f, 14f), 2f)
                    drawLine(TextPrimary, Offset(73f, 14f), Offset(77f, 22f), 2f)
                }
                if (mood == "popcorn" || mood == "wow") for (x in listOf(12f, 83f)) {
                    drawLine(butter, Offset(x, 9f), Offset(x, 21f), 3f, StrokeCap.Round)
                    drawLine(butter, Offset(x - 5f, 15f), Offset(x + 5f, 15f), 3f, StrokeCap.Round)
                }
            }
        }
    }
}
