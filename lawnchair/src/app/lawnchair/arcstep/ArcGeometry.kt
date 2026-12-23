package app.lawnchair.arcstep

import kotlin.math.*

data class Pt(val x: Float, val y: Float) {
    fun dist(p: Pt) = hypot(x - p.x, y - p.y)
}
data class WheelLayout(val center: Pt, val nodes: List<Pt>, val iconRadius: Float, val controlRadius: Float, val hitRadius: Float = iconRadius)

object Radial {
    /**
     * Fixed compass slots. Move the whole wheel away from the edges, never rotate or
     * individually clamp its nodes. Reserve room for captions and the central control.
     */
    fun stable(origin: Pt, w: Float, h: Float, n: Int, wanted: Float, padding: Float, icon: Float, touchPadding: Float = 6f): WheelLayout {
        val half = min(w, h) / 2f
        val inset = padding.coerceIn(0f, (half - 1f).coerceAtLeast(0f))
        val radius = min(wanted, (half - inset).coerceAtLeast(0f))
        val margin = radius + inset
        val center = Pt(origin.x.coerceIn(margin, max(margin, w - margin)),
            origin.y.coerceIn(margin, max(margin, h - margin)))
        val spacing = if (n > 1) 2f * radius * sin(PI / n).toFloat() else radius * 2
        val r = min(icon, min((spacing / 2f - 4f).coerceAtLeast(0f), radius * .31f))
        val control = min(icon, radius * .28f)
        val nodes = (0 until n).map { i ->
            val a = -PI / 2 + i * 2 * PI / n
            Pt(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat())
        }
        val hitRadius = min(r + touchPadding, min(spacing / 2f - 1f, radius - control - 2f).coerceAtLeast(r))
        return WheelLayout(center, nodes, r, control, hitRadius)
    }

    fun hit(finger: Pt, layout: WheelLayout, available: (Int) -> Boolean): Int =
        layout.nodes.indices.filter(available)
            .minByOrNull { layout.nodes[it].dist(finger) }
            ?.takeIf { layout.nodes[it].dist(finger) <= layout.hitRadius }
            ?: -1

    const val TAP_NONE = -1
    const val TAP_CONTROL = -2

    /**
     * A discrete tap targets what was drawn on screen, not a future destination.
     * Keep continuous drag hit-testing on the final, fixed compass layout.
     */
    fun tapHit(finger: Pt, layout: WheelLayout, from: Pt, raw: Float,
        controlPadding: Float, available: (Int) -> Boolean): Int {
        val progress = ease(raw)
        val center = mix(from, layout.center, progress)
        if (finger.dist(center) <= layout.controlRadius + controlPadding) return TAP_CONTROL
        if (raw <= .12f) return TAP_NONE
        val scale = .65f + .35f * progress
        return layout.nodes.indices.filter(available)
            .minByOrNull { mix(from, layout.nodes[it], progress).dist(finger) }
            ?.takeIf { mix(from, layout.nodes[it], progress).dist(finger) <= layout.hitRadius * scale }
            ?: TAP_NONE
    }

    fun mix(a: Pt, b: Pt, fraction: Float): Pt =
        Pt(a.x + (b.x - a.x) * fraction, a.y + (b.y - a.y) * fraction)

    fun ease(fraction: Float): Float = 1f - (1f - fraction.coerceIn(0f, 1f)).pow(3)
}

object Groups {
    const val OTHER = "Разобрать"
    val stock=listOf("Игры","Общение","Фото и видео","Музыка","Инструменты","Навигация","Новости","Финансы",OTHER)
    fun choose(pkg:String, category:Int, override:String?):String = override ?: when {
        pkg in setOf("com.google.android.youtube","com.instagram.android","com.zhiliaoapp.musically","com.ss.android.ugc.trill") -> "Фото и видео"
        pkg in setOf("com.samsung.android.dialer","com.google.android.dialer","com.android.dialer","org.telegram.messenger","org.thunderdog.challegram","com.whatsapp","com.discord","org.signal.signal","com.viber.voip","com.google.android.gm") -> "Общение"
        pkg in setOf("com.monobank.universal","ua.privatbank.ap24","com.google.android.apps.walletnfcrel","com.samsung.android.spay") -> "Финансы"
        else -> when(category) {
            0 -> "Игры"; 1 -> "Музыка"; 2,3 -> "Фото и видео"; 4 -> "Общение"
            5 -> "Новости"; 6 -> "Навигация"; 7,8 -> "Инструменты"; else -> OTHER
        }
    }
}
