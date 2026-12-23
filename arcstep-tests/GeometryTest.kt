package app.lawnchair.arcstep
import kotlin.math.*
fun main() {
    var checks=0
    fun test(c:Boolean,desc:String){check(c){desc};checks++}
    val w=360f;val h=680f
    for(n in 1..12) {
        for(x in listOf(0f,1f,20f,100f,180f,340f,359f,360f)) for(y in listOf(0f,1f,24f,230f,340f,655f,679f,680f)) {
            val center=Pt(x,y)
            val pts=Radial.points(center,w,h,n,114f,33f)
            test(pts.size==n,"size for $center and $n")
            for((i,p) in pts.withIndex()){
                test(p.x in 33f..327f && p.y in 33f..647f,"outside: $center / $i / $p")
                test(Radial.pick(center,p,pts,26f,190f)==i,"can't pick $i / $center / $p for $n")
            }
            test(Radial.pick(center,center,pts,26f,190f)==-1,"center must cancel")
        }
    }
    val mid=Pt(180f,340f)
    test(Radial.cancel(mid,Pt(-1f,340f),22f,w,h),"outside must cancel")
    test(Radial.cancel(mid,Pt(181f,341f),22f,w,h),"near center must cancel")
    test(!Radial.cancel(mid,Pt(181f,240f),22f,w,h),"valid slot should not cancel")
    test(Radial.pick(mid,Pt(180f,12f),Radial.points(mid,w,h,6,114f,33f),26f,190f)==-1,"overshoot must cancel")
    test(Groups.choose("org.telegram.messenger",-1,null)=="Общение","known package")
    test(Groups.choose("org.telegram.messenger",-1,"Учёба")=="Учёба","manual overrides survive")
    test(Groups.choose("example.game",0,null)=="Игры","Android category")
    test(Groups.choose("example.unknown",-1,null)==Groups.OTHER,"uncertain category has a home")
    println("OK: $checks gesture and classification checks")
}
