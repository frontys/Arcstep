/*
 * Copyright 2026 Arcstep contributors
 * Licensed under the Apache License, Version 2.0.
 */
package app.lawnchair.arcstep

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.ColorUtils
import app.lawnchair.theme.color.tokens.ColorTokens

/** One tonal system shared with Lawnchair's wallpaper/accent preferences. */
internal class ArcPalette(context: Context) {
    private val neutral = ColorTokens.Neutral1_900.resolveColor(context)
    val scrim = if (ColorUtils.calculateLuminance(neutral) < .24) neutral else 0xff171b20.toInt()
    private val candidateSurface = ColorTokens.Neutral1_800.resolveColor(context)
    val surface = if (ColorUtils.calculateLuminance(candidateSurface) < .27) candidateSurface else 0xff23282d.toInt()
    private val candidateAccent = ColorTokens.Accent1_200.resolveColor(context)
    private fun contrast(color: Int, background: Int, ratio: Double): Int =
        if (ColorUtils.calculateContrast(color, background) >= ratio) color
        else if (ColorUtils.calculateContrast(Color.WHITE, background) >= ratio) Color.WHITE else Color.BLACK
    val accent = contrast(candidateAccent, surface, 4.5)
    val selected = ColorUtils.blendARGB(surface, accent, .20f)
    val ink = contrast(ColorTokens.Neutral1_50.resolveColor(context), scrim, 4.5)
    val nodeInk = contrast(ColorTokens.Neutral1_50.resolveColor(context), surface, 4.5)
    val activeInk = contrast(nodeInk, selected, 4.5)
    val outline = ColorUtils.blendARGB(surface, nodeInk, .30f)
    val connector = ColorUtils.blendARGB(scrim, ink, .28f)
}

/** Recognizable 24-unit vector glyphs; no platform-font or emoji rendering variance. */
internal class ArcGlyphs {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.9f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    fun draw(canvas: Canvas, name: String, point: Pt, size: Float, color: Int) {
        val unit = size / 24f
        canvas.save()
        canvas.translate(point.x - size / 2, point.y - size / 2)
        canvas.scale(unit, unit)
        paint.color = color
        paint.style = Paint.Style.STROKE
        path.reset()
        fun lines(vararg coords: Float) {
            path.reset()
            path.moveTo(coords[0], coords[1])
            for (i in 2 until coords.size step 2) path.lineTo(coords[i], coords[i + 1])
            canvas.drawPath(path, paint)
        }
        fun dot(x: Float, y: Float) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(x, y, 1.35f, paint)
            paint.style = Paint.Style.STROKE
        }
        when (name) {
            "×" -> { lines(6f, 6f, 18f, 18f); lines(18f, 6f, 6f, 18f) }
            "←" -> { lines(10f, 5f, 3f, 12f, 10f, 19f); lines(4f, 12f, 21f, 12f) }
            "Игры" -> {
                canvas.drawRoundRect(3f, 7f, 21f, 17f, 4f, 4f, paint)
                lines(6f, 12f, 11f, 12f); lines(8.5f, 9.5f, 8.5f, 14.5f)
                dot(15.5f, 11f); dot(18f, 13.5f)
            }
            "Общение" -> { canvas.drawRoundRect(3f, 4f, 21f, 17f, 4f, 4f, paint); lines(6f, 17f, 6f, 21f, 11f, 17f); dot(8f, 10.5f); dot(12f, 10.5f); dot(16f, 10.5f) }
            "Фото и видео" -> { canvas.drawRoundRect(3f, 6f, 21f, 19f, 3f, 3f, paint); canvas.drawCircle(12f, 12.5f, 3.5f, paint); lines(8f, 6f, 10f, 3.5f, 14f, 3.5f, 16f, 6f) }
            "Музыка" -> { lines(10f, 17f, 10f, 5f, 20f, 3f, 20f, 15f); lines(10f, 9f, 20f, 7f); canvas.drawOval(5f, 15f, 10f, 20f, paint); canvas.drawOval(15f, 13f, 20f, 18f, paint) }
            "Инструменты" -> { lines(5f, 20f, 13f, 12f, 17f, 12f, 21f, 8f, 19f, 3f, 16f, 7f, 12f, 7f, 10f, 3f, 7f, 7f, 7f, 11f, 3f, 16f, 5f, 20f) }
            "Навигация" -> lines(4f, 4f, 21f, 11f, 13f, 14f, 10f, 21f, 4f, 4f)
            "Новости" -> { canvas.drawRoundRect(4f, 3f, 20f, 21f, 2f, 2f, paint); lines(8f, 7f, 16f, 7f); lines(8f, 11f, 16f, 11f); lines(8f, 15f, 16f, 15f) }
            "Финансы" -> { canvas.drawCircle(12f, 12f, 9f, paint); lines(12f, 6f, 12f, 18f); lines(15f, 8f, 9f, 8f, 8f, 11f, 16f, 13f, 15f, 16f, 9f, 16f) }
            "Экран" -> { canvas.drawRoundRect(3f, 5f, 21f, 19f, 3f, 3f, paint); lines(3f, 15f, 21f, 15f); dot(12f, 17f) }
            "Ещё", Groups.OTHER -> { dot(6f, 12f); dot(12f, 12f); dot(18f, 12f) }
            else -> { canvas.drawRoundRect(3f, 5f, 21f, 19f, 3f, 3f, paint); lines(3f, 9f, 9f, 9f, 11f, 6f) }
        }
        canvas.restore()
    }
}
