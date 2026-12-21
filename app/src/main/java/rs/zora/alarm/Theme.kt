package rs.zora.alarm

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp

val ZBg = Color(0xFF0A0B0D)
val ZCard = Color(0xFF15171B)
val ZCard2 = Color(0xFF1F2228)
val ZInk = Color(0xFFEDEFF3)
val ZMute = Color(0xFF8B929E)
val ZAcc = Color(0xFF4FA3F7)
val ZIce = Color(0xFFA9D8FF)
val ZLine = Color(0xFF25282F)
val ZOnAcc = Color(0xFF04121F)

@Composable
fun ZoraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = ZAcc, onPrimary = ZOnAcc, secondary = ZIce,
            background = ZBg, onBackground = ZInk, surface = ZBg, onSurface = ZInk,
            surfaceVariant = ZCard, onSurfaceVariant = ZMute, outline = ZLine,
        ),
        content = content,
    )
}

/** Tanke ikonice za prognozu, crtane linijama. */
@Composable
fun WxIcon(code: Int, size: Dp) {
    Canvas(Modifier.size(size)) {
        val u = this.size.width / 48f
        val sw = 1.6f * u
        when (wxKind(code)) {
            0 -> sun(u, sw)
            2 -> { cloud(u, sw, 0f); rain(u, sw) }
            3 -> { cloud(u, sw, 0f); snow(u) }
            4 -> for (i in 0..3) drawLine(ZMute, Offset(10 * u, (16 + i * 6) * u), Offset(38 * u, (16 + i * 6) * u), sw, StrokeCap.Round)
            5 -> {
                cloud(u, sw, 0f)
                drawLine(ZIce, Offset(26 * u, 30 * u), Offset(21 * u, 38 * u), sw, StrokeCap.Round)
                drawLine(ZIce, Offset(21 * u, 38 * u), Offset(27 * u, 38 * u), sw, StrokeCap.Round)
                drawLine(ZIce, Offset(27 * u, 38 * u), Offset(23 * u, 45 * u), sw, StrokeCap.Round)
            }
            else -> cloud(u, sw, 6f)
        }
    }
}

private fun DrawScope.sun(u: Float, sw: Float) {
    drawCircle(ZIce, 8 * u, Offset(24 * u, 24 * u), style = Stroke(sw))
    for (i in 0 until 8) {
        val a = Math.toRadians(i * 45.0)
        val c = Math.cos(a).toFloat()
        val s = Math.sin(a).toFloat()
        drawLine(ZIce, Offset((24 + 12 * c) * u, (24 + 12 * s) * u), Offset((24 + 17 * c) * u, (24 + 17 * s) * u), sw, StrokeCap.Round)
    }
}

private fun DrawScope.cloud(u: Float, sw: Float, dy: Float) {
    val st = Stroke(sw)
    drawArc(ZMute, 180f, 180f, false, Offset(9 * u, (14 + dy) * u), Size(16 * u, 16 * u), style = st)
    drawArc(ZMute, 200f, 160f, false, Offset(19 * u, (9 + dy) * u), Size(20 * u, 20 * u), style = st)
    drawLine(ZMute, Offset(9 * u, (22 + dy) * u), Offset(9 * u, (24 + dy) * u), sw)
    drawLine(ZMute, Offset(39 * u, (19 + dy) * u), Offset(39 * u, (24 + dy) * u), sw)
    drawLine(ZMute, Offset(9 * u, (24 + dy) * u), Offset(39 * u, (24 + dy) * u), sw, StrokeCap.Round)
}

private fun DrawScope.rain(u: Float, sw: Float) {
    for (x in listOf(16f, 24f, 32f)) drawLine(ZAcc, Offset(x * u, 30 * u), Offset((x - 3) * u, 38 * u), sw, StrokeCap.Round)
}

private fun DrawScope.snow(u: Float) {
    for (p in listOf(16f to 32f, 24f to 36f, 32f to 32f, 20f to 42f, 28f to 42f)) drawCircle(ZAcc, 1.7f * u, Offset(p.first * u, p.second * u))
}
