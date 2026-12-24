package com.kai.netsentinel.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material3.LocalContentColor
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class GlyphKind {
    WIFI, MOBILE, VPN, SHIELD, POWER, SEARCH, SORT, CLOSE,
    CHEVRON_DOWN, CHEVRON_UP, REFRESH, CLOCK, INFO, BOLT, FILTER, CHECK,
}

@Composable
fun Glyph(
    kind: GlyphKind,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    strokeScale: Float = 1f,
) {
    val color = if (tint == Color.Unspecified) LocalContentColor.current else tint
    Canvas(modifier) {
        val s = min(size.width, size.height)
        val ox = (size.width - s) / 2f
        val oy = (size.height - s) / 2f
        fun x(f: Float) = ox + s * f
        fun y(f: Float) = oy + s * f
        val sw = s * 0.095f * strokeScale
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (kind) {
            GlyphKind.WIFI -> {
                val cx = x(0.5f)
                val cy = y(0.84f)
                for (r in floatArrayOf(0.17f, 0.35f, 0.53f)) {
                    drawArc(
                        color = color,
                        startAngle = 225f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = Offset(cx - s * r, cy - s * r),
                        size = Size(s * 2f * r, s * 2f * r),
                        style = Stroke(width = sw, cap = StrokeCap.Round),
                    )
                }
                drawCircle(color = color, radius = s * 0.075f, center = Offset(cx, cy - s * 0.04f))
            }

            GlyphKind.MOBILE -> {
                val heights = floatArrayOf(0.24f, 0.44f, 0.64f, 0.84f)
                val barW = s * 0.13f
                for (i in heights.indices) {
                    val left = x(0.18f + i * 0.18f)
                    val h = s * heights[i]
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(left, y(0.88f) - h),
                        size = Size(barW, h),
                        cornerRadius = CornerRadius(s * 0.04f),
                    )
                }
            }

            GlyphKind.VPN -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x(0.20f), y(0.46f)),
                    size = Size(s * 0.60f, s * 0.40f),
                    cornerRadius = CornerRadius(s * 0.09f),
                )
                drawArc(
                    color = color,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(x(0.29f), y(0.10f)),
                    size = Size(s * 0.42f, s * 0.68f),
                    style = Stroke(width = sw, cap = StrokeCap.Round),
                )
                drawCircle(color = Color(0xFF081120), radius = s * 0.045f, center = Offset(x(0.5f), y(0.63f)))
                drawLine(
                    color = Color(0xFF081120),
                    start = Offset(x(0.5f), y(0.64f)),
                    end = Offset(x(0.5f), y(0.73f)),
                    strokeWidth = sw * 0.65f,
                    cap = StrokeCap.Round,
                )
            }

            GlyphKind.SHIELD -> {
                val p = Path().apply {
                    moveTo(x(0.50f), y(0.07f))
                    lineTo(x(0.85f), y(0.21f))
                    lineTo(x(0.85f), y(0.50f))
                    lineTo(x(0.76f), y(0.72f))
                    lineTo(x(0.50f), y(0.92f))
                    lineTo(x(0.24f), y(0.72f))
                    lineTo(x(0.15f), y(0.50f))
                    lineTo(x(0.15f), y(0.21f))
                    close()
                }
                drawPath(p, color = color.copy(alpha = 0.14f))
                drawPath(p, color = color, style = stroke)
                val pulse = Path().apply {
                    moveTo(x(0.33f), y(0.50f))
                    lineTo(x(0.43f), y(0.50f))
                    lineTo(x(0.49f), y(0.35f))
                    lineTo(x(0.56f), y(0.64f))
                    lineTo(x(0.61f), y(0.50f))
                    lineTo(x(0.68f), y(0.50f))
                }
                drawPath(pulse, color = color, style = Stroke(width = sw * 0.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            GlyphKind.POWER -> {
                drawArc(
                    color = color,
                    startAngle = -58f,
                    sweepAngle = 296f,
                    useCenter = false,
                    topLeft = Offset(x(0.18f), y(0.24f)),
                    size = Size(s * 0.64f, s * 0.64f),
                    style = stroke,
                )
                drawLine(color, Offset(x(0.5f), y(0.08f)), Offset(x(0.5f), y(0.50f)), strokeWidth = sw, cap = StrokeCap.Round)
            }

            GlyphKind.SEARCH -> {
                drawCircle(color = color, radius = s * 0.255f, center = Offset(x(0.43f), y(0.43f)), style = stroke)
                drawLine(color, Offset(x(0.62f), y(0.62f)), Offset(x(0.86f), y(0.86f)), strokeWidth = sw, cap = StrokeCap.Round)
            }

            GlyphKind.SORT -> {
                drawLine(color, Offset(x(0.18f), y(0.25f)), Offset(x(0.82f), y(0.25f)), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(color, Offset(x(0.18f), y(0.50f)), Offset(x(0.64f), y(0.50f)), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(color, Offset(x(0.18f), y(0.75f)), Offset(x(0.46f), y(0.75f)), strokeWidth = sw, cap = StrokeCap.Round)
            }

            GlyphKind.CLOSE -> {
                drawLine(color, Offset(x(0.24f), y(0.24f)), Offset(x(0.76f), y(0.76f)), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(color, Offset(x(0.76f), y(0.24f)), Offset(x(0.24f), y(0.76f)), strokeWidth = sw, cap = StrokeCap.Round)
            }

            GlyphKind.CHEVRON_DOWN, GlyphKind.CHEVRON_UP -> {
                val down = kind == GlyphKind.CHEVRON_DOWN
                val p = Path().apply {
                    moveTo(x(0.22f), y(if (down) 0.36f else 0.64f))
                    lineTo(x(0.50f), y(if (down) 0.66f else 0.34f))
                    lineTo(x(0.78f), y(if (down) 0.36f else 0.64f))
                }
                drawPath(p, color = color, style = stroke)
            }

            GlyphKind.REFRESH -> {
                drawArc(
                    color = color,
                    startAngle = -40f,
                    sweepAngle = 310f,
                    useCenter = false,
                    topLeft = Offset(x(0.16f), y(0.16f)),
                    size = Size(s * 0.68f, s * 0.68f),
                    style = stroke,
                )
                drawLine(color, Offset(x(0.36f), y(0.06f)), Offset(x(0.5f), y(0.17f)), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(color, Offset(x(0.36f), y(0.27f)), Offset(x(0.5f), y(0.17f)), strokeWidth = sw, cap = StrokeCap.Round)
            }

            GlyphKind.CLOCK -> {
                drawCircle(color = color, radius = s * 0.36f, center = Offset(x(0.5f), y(0.5f)), style = stroke)
                drawLine(color, Offset(x(0.5f), y(0.28f)), Offset(x(0.5f), y(0.52f)), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(color, Offset(x(0.5f), y(0.52f)), Offset(x(0.66f), y(0.60f)), strokeWidth = sw, cap = StrokeCap.Round)
            }

            GlyphKind.INFO -> {
                drawCircle(color = color, radius = s * 0.36f, center = Offset(x(0.5f), y(0.5f)), style = stroke)
                drawCircle(color = color, radius = s * 0.055f, center = Offset(x(0.5f), y(0.32f)))
                drawLine(color, Offset(x(0.5f), y(0.46f)), Offset(x(0.5f), y(0.70f)), strokeWidth = sw, cap = StrokeCap.Round)
            }

            GlyphKind.BOLT -> {
                val p = Path().apply {
                    moveTo(x(0.57f), y(0.06f))
                    lineTo(x(0.23f), y(0.55f))
                    lineTo(x(0.46f), y(0.55f))
                    lineTo(x(0.40f), y(0.94f))
                    lineTo(x(0.77f), y(0.42f))
                    lineTo(x(0.54f), y(0.42f))
                    close()
                }
                drawPath(p, color = color)
            }

            GlyphKind.FILTER -> {
                val ys = floatArrayOf(0.25f, 0.50f, 0.75f)
                val knobs = floatArrayOf(0.36f, 0.64f, 0.44f)
                for (i in ys.indices) {
                    drawLine(color, Offset(x(0.16f), y(ys[i])), Offset(x(0.84f), y(ys[i])), strokeWidth = sw, cap = StrokeCap.Round)
                    drawCircle(color = color, radius = s * 0.085f, center = Offset(x(knobs[i]), y(ys[i])))
                }
            }

            GlyphKind.CHECK -> {
                val p = Path().apply {
                    moveTo(x(0.20f), y(0.52f))
                    lineTo(x(0.42f), y(0.74f))
                    lineTo(x(0.82f), y(0.28f))
                }
                drawPath(p, color = color, style = stroke)
            }
        }
    }
}
