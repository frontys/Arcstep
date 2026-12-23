package app.lawnchair.arcstep

fun main() {
    var checks = 0
    for ((width,height) in listOf(360f to 680f, 400f to 860f, 680f to 360f, 230f to 300f)) {
        for (from in listOf(Pt(0f,0f), Pt(width/2,height/2), Pt(width,height), Pt(width/2, 0f))) {
            for (n in 1..12) {
                val layout = Radial.stable(from, width,height,n,119f,38f,20f,5f)
                for (raw in listOf(0f,.1f,.12f,.13f,.2f,.35f,.5f,.75f,.95f,1f)) {
                    val progress = Radial.ease(raw)
                    val center = Radial.mix(from,layout.center,progress)
                    check(Radial.tapHit(center,layout,from,raw,5f){ true } == Radial.TAP_CONTROL)
                    checks++
                    for ((i,target) in layout.nodes.withIndex()) {
                        val point = Radial.mix(from,target,progress)
                        val hit = Radial.tapHit(point,layout,from,raw,5f){ true }
                        val expected = when {
                            point.dist(center) <= layout.controlRadius + 5f -> Radial.TAP_CONTROL
                            raw <= .12f -> Radial.TAP_NONE
                            else -> i
                        }
                        check(hit == expected) { "wrong visible target $hit, expected $expected, raw=$raw" }
                        checks++
                        if (expected == i) {
                            check(Radial.tapHit(point,layout,from,raw,5f){ it==i } == i)
                            check(Radial.tapHit(point,layout,from,raw,5f){ false } == Radial.TAP_NONE)
                            checks += 2
                        }
                        if (raw == 1f) {
                            check(Radial.hit(target,layout){ true } == i)
                            checks++
                        }
                    }
                }
            }
        }
    }
    println("OK: $checks visible animated tap/control assertions across edge and center layouts")
}
