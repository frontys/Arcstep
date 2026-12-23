package app.lawnchair.arcstep

import kotlin.math.*

data class Pt(val x: Float, val y: Float) {
    fun dist(p: Pt) = hypot(x - p.x, y - p.y)
}
object Radial {
    // Keep physical sizes, then choose the widest useful arc inside the surface.
    fun points(o: Pt, w: Float, h: Float, n: Int, radius: Float, inset: Float): List<Pt> {
        if (n<=0 || w<=2*inset || h<=2*inset) return emptyList()
        fun at(a: Double) = Pt(o.x + radius*cos(a).toFloat(), o.y + radius*sin(a).toFloat())
        fun safe(p: Pt) = p.x >= inset && p.x <= w-inset && p.y >= inset && p.y <= h-inset
        val full = (0 until n).map { at(-PI/2 + it*2*PI/n) }
        if (full.all { safe(it) }) return full
        val inward = atan2((h/2-o.y).toDouble(),(w/2-o.x).toDouble())
        for (sweep in listOf(220,195,170,145,120,100)) {
            for (offset in listOf(0,15,-15,30,-30,45,-45,60,-60,75,-75,90,-90)) {
                val c = inward + offset*PI/180
                val arc = (0 until n).map { i ->
                    at(c + (if(n==1) 0.0 else i.toDouble()/(n-1)-0.5)*sweep*PI/180)
                }
                if (arc.all { safe(it) }) return arc
            }
        }
        return (0 until n).map { i ->
            val p = at(inward + (if(n==1) 0.0 else i.toDouble()/(n-1)-0.5)*120*PI/180)
            Pt(p.x.coerceIn(inset,w-inset), p.y.coerceIn(inset,h-inset))
        }
    }
    fun pick(origin: Pt, finger: Pt, points: List<Pt>, dead: Float, range: Float): Int {
        val d = origin.dist(finger)
        if (d < dead || d > range || points.isEmpty()) return -1
        val closest = points.indices.minByOrNull { points[it].dist(finger) } ?: return -1
        val q=points[closest]
        val dot=(q.x-origin.x)*(finger.x-origin.x)+(q.y-origin.y)*(finger.y-origin.y)
        return if (dot > 0f && finger.dist(q) <= range*0.58f) closest else -1
    }
    fun cancel(o:Pt, p:Pt, dead:Float, w:Float, h:Float) =
        p.x < 0 || p.y < 0 || p.x > w || p.y > h || o.dist(p) <= dead
}
object Groups {
    const val OTHER = "Разобрать"
    val stock=listOf("Игры","Общение","Фото и видео","Музыка","Инструменты","Навигация","Новости","Финансы",OTHER)
    fun choose(pkg:String, category:Int, override:String?):String = override ?: when {
        pkg in setOf("com.google.android.youtube","com.instagram.android","com.zhiliaoapp.musically","com.ss.android.ugc.trill") -> "Фото и видео"
        pkg in setOf("org.telegram.messenger","org.thunderdog.challegram","com.whatsapp","com.discord","org.signal.signal","com.viber.voip","com.google.android.gm") -> "Общение"
        pkg in setOf("com.monobank.universal","ua.privatbank.ap24","com.google.android.apps.walletnfcrel","com.samsung.android.spay") -> "Финансы"
        else -> when(category) {
            0 -> "Игры"; 1 -> "Музыка"; 2,3 -> "Фото и видео"; 4 -> "Общение"
            5 -> "Новости"; 6 -> "Навигация"; 7,8 -> "Инструменты"; else -> OTHER
        }
    }
}
