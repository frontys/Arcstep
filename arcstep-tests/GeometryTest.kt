package app.lawnchair.arcstep

import kotlin.math.*

fun main() {
    var checks = 0
    fun test(c: Boolean, desc: String) { check(c) { desc }; checks++ }
    for ((w, h) in listOf(360f to 680f, 400f to 860f, 680f to 360f, 230f to 300f, 540f to 1200f)) {
        for (n in 1..12) {
            for (x in listOf(0f, 1f, w * .1f, w * .5f, w * .9f, w - 1, w))
                for (y in listOf(0f, 1f, h * .1f, h * .5f, h * .9f, h - 1, h)) {
                    val origin = Pt(x, y)
                    val layout = Radial.stable(origin, w, h, n, 119f, 38f, 19f)
                    test(layout.nodes.size == n, "size")
                    test(layout.hitRadius >= layout.iconRadius, "touch target contains icon")
                    test(layout.nodes[0].y < layout.center.y && abs(layout.nodes[0].x - layout.center.x) < .001f, "first item stays above center")
                    for ((i, p) in layout.nodes.withIndex()) {
                        test(p.x in 37.99f..(w - 37.99f) && p.y in 37.99f..(h - 37.99f), "inside")
                        test(p.dist(layout.center) > layout.iconRadius + layout.controlRadius + 3f, "center control overlaps icon")
                        test(Radial.hit(p, layout) { true } == i, "correct hit")
                        test(Radial.hit(p, layout) { it != i } == -1, "hidden slot must not select")
                        for (q in layout.nodes.drop(i + 1)) {
                            test(p.dist(q) > 2f * layout.iconRadius + 3f, "node collision")
                            test(p.dist(q) > 2f * layout.hitRadius, "touch collision")
                        }
                        val rel = Radial.stable(Pt(w / 2f, h / 2f), w, h, n, 119f, 38f, 19f)
                        test(abs(p.x - layout.center.x - (rel.nodes[i].x - rel.center.x)) < .01f &&
                            abs(p.y - layout.center.y - (rel.nodes[i].y - rel.center.y)) < .01f, "direction changed")
                    }
                    test(Radial.hit(layout.center, layout) { true } == -1, "control cannot hit an app")
                }
        }
    }
    test(Radial.mix(Pt(0f, 0f), Pt(10f, 5f), 0f) == Pt(0f, 0f), "start animation")
    test(Radial.mix(Pt(0f, 0f), Pt(10f, 5f), 1f) == Pt(10f, 5f), "end animation")
    test(Radial.ease(0f) == 0f && Radial.ease(1f) == 1f, "easing endpoints")
    test((1..99).all { Radial.ease(it / 100f) >= Radial.ease((it - 1) / 100f) }, "monotonic easing")
    test(Groups.choose("com.samsung.android.dialer", -1, null) == "Общение", "phone category")
    test(Groups.choose("org.telegram.messenger", -1, "Учёба") == "Учёба", "override")
    test(Groups.choose("example.game", 0, null) == "Игры", "category")
    println("OK: $checks wheel layout, hit, direction and animation assertions")
}
