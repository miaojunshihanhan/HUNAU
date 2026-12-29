package com.campusbox.hunau.feature.leave

import kotlin.math.*
import org.json.JSONObject

// 校园局部平面坐标（米），以 GCJ-02 校园中心为原点，东、北为正。
internal data class BusPoint(val x:Double,val y:Double) {
    fun distance(p:BusPoint)=hypot(x-p.x,y-p.y)
}
internal val loop=listOf(
    BusPoint(-232.75,224.61),
    BusPoint(-199.43,258.31),
    BusPoint(-101.43,323.24),
    BusPoint(-49.49,338.26),
    BusPoint(46.06,357.49),
    BusPoint(158.76,363.05),
    BusPoint(241.08,365.28),
    BusPoint(245.49,291.89),
    BusPoint(247.74,245.18),
    BusPoint(253.33,77.06),
    BusPoint(258.23,-79.50),
    BusPoint(265.58,-173.13),
    BusPoint(347.61,-171.24),
    BusPoint(347.41,-263.53),
    BusPoint(354.76,-365.28),
    BusPoint(138.18,-364.16),
    BusPoint(-31.36,-363.05),
    BusPoint(-248.92,-360.83),
    BusPoint(-302.33,-280.77),
    BusPoint(-325.36,-232.95),
    BusPoint(-337.12,-199.60),
    BusPoint(-350.84,-120.65),
    BusPoint(-354.76,-58.38),
    BusPoint(-348.39,3.89),
    BusPoint(-332.22,55.04),
    BusPoint(-323.40,86.18),
    BusPoint(-295.96,144.00),
    BusPoint(-257.25,199.60)
)
internal val stops=linkedMapOf(0 to "红旗市场",2 to "丰泽公寓",4 to "丰泽公寓南门",5 to "修业广场",
    6 to "金岸公寓",9 to "图书馆",10 to "东田径场",11 to "芷兰二食堂",15 to "二教南",16 to "七教南",17 to "西南角",21 to "十三教")
private val distances=loop.indices.runningFold(0.0){ total,i -> total+loop[i].distance(loop[(i+1)%loop.size]) }
internal val loopLength=distances.last()
private fun ahead(d:Double)=d.mod(loopLength)

internal fun alongLoop(meters:Double):BusPoint {
    val d=ahead(meters)
    val i=distances.indexOfFirst { it>d }.let { if(it<1) 0 else it-1 }
    val a=loop[i]
    val b=loop[(i+1)%loop.size]
    val t=(d-distances[i])/(distances[i+1]-distances[i])
    return BusPoint(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t)
}

// 绘制和点击使用同一条里程曲线。预测仍用最新定位，不能跟着动画滞后。
internal data class BusMotion(val start:Double, val delta:Double=0.0, val time:Long=0,
                              private val initial:Double=0.0,private val catchingUp:Boolean=false) {
    // 先按制动距离选择加速方向，再匀速、减速。重定位时沿用当前速度，长距离也不瞬移。
    private val acceleration=2.0
    private val axis=if(delta<initial*abs(initial)/(2*acceleration)) -1.0 else 1.0
    private val u=axis*initial
    private val peak=min(7.5,sqrt(max(0.0,acceleration*axis*delta+u*u/2)))
    private val ramp=(peak-u)/acceleration
    private val endRamp=(peak*peak-u*u)/(2*acceleration)
    private val cruise=if(peak==0.0) 0.0 else max(0.0,(axis*delta-endRamp-peak*peak/(2*acceleration))/peak)
    val duration=if(catchingUp) (abs(delta)/20).coerceIn(0.4,2.0) else ramp+cruise+peak/acceleration
    fun active(now:Long)=duration>0 && (now-time)/1000.0<duration
    fun velocity(now:Long):Double {
        val t=max(0.0,(now-time)/1000.0)
        if(catchingUp) {
            val s=min(1.0,t/duration)
            return (1-s)*(6*s*delta/duration+initial*(1-3*s))
        }
        return axis*minOf(u+acceleration*t,peak,acceleration*max(0.0,duration-t))
    }
    fun at(now:Long):Double {
        val t=max(0.0,(now-time)/1000.0)
        val left=duration-t
        return ahead(start+when {
            left<=0 -> delta
            // 三次 Hermite 曲线继承换目标瞬间的速度，到达时速度为零。
            catchingUp -> {
                val s=t/duration
                delta*s*s*(3-2*s)+initial*t*(1-s)*(1-s)
            }
            t<ramp -> axis*t*(u+acceleration*t/2)
            t<ramp+cruise -> axis*(endRamp+peak*(t-ramp))
            else -> delta-axis*acceleration*left*left/2
        })
    }
    fun to(target:Double,now:Long,recovering:Boolean=false):BusMotion {
        val current=at(now)
        val gap=ahead(target-current+loopLength/2)-loopLength/2
        val speed=velocity(now)
        // 追赶途中即使新目标很近，也不能突然切回常规限速。
        if(recovering || abs(gap)>60 || (catchingUp && active(now))) {
            if(gap==0.0 && speed==0.0) return BusMotion(current)
            return BusMotion(current,gap,now,speed,catchingUp=true)
        }
        return if(abs(gap)<1.5 && speed==0.0) BusMotion(current) else BusMotion(current,gap,now,speed)
    }
}

internal fun busAngle(pos:Double,direction:Int):Double {
    val d=if(direction<0) -6.0 else 6.0
    val a=alongLoop(pos-d)
    val b=alongLoop(pos+d)
    return atan2(a.y-b.y,b.x-a.x)
}

internal fun nearest(p:BusPoint)=stops.keys.minBy { p.distance(loop[it]) }
internal fun localPoint(lat:Double,lng:Double)=BusPoint((lng-113.08241)*98000,(lat-28.181255)*111195)

// 在校内用中心点处的 WGS84 到 GCJ-02 偏移近似，手机位置不上传。
internal fun devicePoint(lat:Double,lng:Double)=localPoint(lat-0.003170,lng+0.005868)
internal data class Shuttle(val id:Int,val point:BusPoint,val position:Double,val direction:Int,val moved:Long,
    val motion:BusMotion=BusMotion(position),val parked:Boolean=false,val reverseMeters:Double=0.0,val waiting:Boolean=false,
    val syncOnFix:Boolean=false) {
    val expiresAt get()=moved+60_000L
    fun expired(now:Long)=now>=expiresAt
    val nearby get()=stops.getValue(nearest(alongLoop(if(waiting) motion.start else position)))
    val nextStop get()=if(waiting || direction==0) null else stops.keys.minBy { remaining(it) }
    val directionText get()=when(direction){1->"顺时针"; -1->"逆时针"; else->"方向待定"}
    fun park(now:Long)=copy(parked=true,waiting=false,motion=BusMotion(motion.at(now)),reverseMeters=0.0)
    // 漏报时保留上次有效定位用于判向，画面冻结在当前帧，不为旧数据续期。
    fun hold(now:Long)=if(waiting) this else copy(waiting=true,motion=BusMotion(motion.at(now)),reverseMeters=0.0)
    // 每辆车独立等待回到前台后的首个有效定位，失败或漏报不能消耗校准标记。
    fun suspendTracking(now:Long)=hold(now).copy(syncOnFix=true)
    fun remaining(stop:Int)=ahead((distances[stop]-position)*direction)
    fun eta(stop:Int):Int {
        val meters=remaining(stop)
        val via=stops.keys.count { remaining(it)>0 && remaining(it)<meters }
        return ceil(meters/250+via*0.25).toInt()
    }
}

// 示意图等距排站，实际站距不同。先换算为从丰泽公寓出发的里程，再对相邻站线性插值。
internal class BusRail(order:List<Int>,private val direction:Int) {
    private val origin=distances[order.first()]
    private val marks=order.map { ahead((distances[it]-origin)*direction) }+loopLength

    fun indexAt(position:Double):Double {
        val d=ahead((position-origin)*direction)
        val end=marks.indexOfFirst { it>=d }.coerceAtLeast(1)
        val start=end-1
        // 站点周围 6 米内对齐站点，避免停车时图标在站点旁轻微漂移。
        if(d-marks[start]<=6) return start.toDouble()
        if(marks[end]-d<=6) return end.toDouble()
        return start+(d-marks[start])/(marks[end]-marks[start])
    }
}

internal fun project(id:Int,p:BusPoint,heading:Double,speed:Double,previous:Shuttle?,now:Long):Shuttle? {
    var best=65.0
    var match:Shuttle?=null
    for(i in loop.indices){
        val a=loop[i]
        val b=loop[(i+1)%loop.size]
        val dx=b.x-a.x
        val dy=b.y-a.y
        val size=hypot(dx,dy)
        val t=(((p.x-a.x)*dx+(p.y-a.y)*dy)/(size*size)).coerceIn(0.0,1.0)
        val gap=p.distance(BusPoint(a.x+t*dx,a.y+t*dy))
        if(gap>=best) continue
        best=gap
        val pos=distances[i]+size*t
        // 首尾跨越时用最短有向距离判断行驶方向。
        val delta=previous?.let { ahead(pos-it.position+loopLength/2)-loopLength/2 } ?: 0.0
        val dot=(sin(Math.toRadians(heading))*dx+cos(Math.toRadians(heading))*dy)/size
        // 低速、弯道的航向可能反复翻转。航向只用于首次定向，之后依据沿线位移。
        var direction=previous?.direction ?: 0
        if(direction==0) {
            direction=when {
                abs(delta) in 10.0..110.0 -> delta.sign.toInt()
                // 校车以顺时针为主，仅靠首帧航向判定逆时针时要求更高的吻合度。
                speed>=4 && heading in 0.0..360.0 && (dot>0.65 || dot< -0.85) -> dot.sign.toInt()
                else -> 0
            }
        } else if(previous!=null && !previous.syncOnFix && now-previous.moved<=15000 && delta*direction<0 && abs(delta)<=110) {
            // 暂存反向偏移，不能让单个漂移点把车画倒退或把到站预测推到下一圈。
            // 至少两次有效反向移动，距已确认位置达到 24 米，才接受掉头。
            val back=abs(delta)
            val prior=previous.reverseMeters
            if(prior>=4 && back>=24 && back>=prior+4) {
                direction = -direction
            } else {
                val evidence=when {
                    back<4 || back<prior-4 -> 0.0
                    prior==0.0 -> back
                    else -> prior
                }
                match=previous.copy(moved=now,parked=false,reverseMeters=evidence)
                continue
            }
        }
        val motion=when {
            previous==null -> BusMotion(pos)
            previous.position==pos && !previous.parked && !previous.waiting -> previous.motion
            else -> previous.motion.to(pos,now,previous.waiting || previous.syncOnFix)
        }
        match=Shuttle(id,p,pos,direction,now,motion)
    }
    return match
}

internal fun decodeBuses(raw:String,old:List<Shuttle>,now:Long):List<Shuttle>{
    val data=JSONObject(raw).getJSONObject("data")
    val gps=data.getJSONArray("gps_data")
    val offline=data.optJSONArray("offline_buses")
    val excluded=(0 until (offline?.length() ?: 0)).map { i ->
        val row=offline?.optJSONObject(i)
        row?.optInt("bus_id",row.optInt("id")) ?: offline?.optInt(i)
    }
    val retained=old.filterNot { it.expired(now) }
    val fresh=(0 until gps.length()).mapNotNull { i ->
        val r=gps.getJSONObject(i)
        val id=r.optInt("bus_id",-1)
        if(id<0 || id in excluded || r.optBoolean("stale") || r.optInt("stale")==1 || !(r.optDouble("age")<30)) return@mapNotNull null
        val prev=retained.find { it.id==id }
        // 停车包可缺坐标，只沿用最近一分钟内的有效行车位置，不续期。
        if(r.optInt("status")==2) return@mapNotNull prev?.park(now)
        val p=localPoint(r.optDouble("lat"),r.optDouble("lng"))
        if(!p.x.isFinite() || !p.y.isFinite()) return@mapNotNull null
        when(r.optInt("status")){
            1 -> project(id,p,r.optDouble("direct"),r.optDouble("speed"),prev,now)
            else -> null
        }
    }.distinctBy { it.id }
    val seen=fresh.mapTo(mutableSetOf()) { it.id }
    return fresh+retained.filterNot { it.id in seen }.map { it.hold(now) }
}
