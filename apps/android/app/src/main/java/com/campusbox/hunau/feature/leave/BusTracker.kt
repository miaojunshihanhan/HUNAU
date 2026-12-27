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
private val length=distances.last()
private fun ahead(d:Double)=(d+length)%length
internal fun nearest(p:BusPoint)=stops.keys.minBy { p.distance(loop[it]) }
internal fun localPoint(lat:Double,lng:Double)=BusPoint((lng-113.08241)*98000,(lat-28.181255)*111195)

// 在校内用中心点处的 WGS84 到 GCJ-02 偏移近似，手机位置不上传。
internal fun devicePoint(lat:Double,lng:Double)=localPoint(lat-0.003170,lng+0.005868)
internal data class Shuttle(val id:Int,val point:BusPoint,val position:Double,val direction:Int,val moved:Long) {
    fun remaining(stop:Int)=ahead((distances[stop]-position)*direction)
    fun eta(stop:Int):Int {
        val meters=remaining(stop)
        val via=stops.keys.count { remaining(it)>0 && remaining(it)<meters }
        return ceil(meters/250+via*0.25).toInt()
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
        val delta=previous?.let { ahead(pos-it.position+length/2)-length/2 } ?: 0.0
        val dot=(sin(Math.toRadians(heading))*dx+cos(Math.toRadians(heading))*dy)/size
        val direction=when {
            abs(delta) in 10.0..110.0 -> delta.sign.toInt()
            speed>=4 && abs(dot)>0.65 -> dot.sign.toInt()
            else -> previous?.direction ?: 0
        }
        match=Shuttle(id,p,pos,direction,now)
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
    return (0 until gps.length()).mapNotNull { i ->
        val r=gps.getJSONObject(i)
        val id=r.optInt("bus_id",-1)
        if(id<0 || id in excluded || r.optBoolean("stale") || r.optInt("stale")==1 || !(r.optDouble("age")<30)) return@mapNotNull null
        val prev=old.find { it.id==id && now-it.moved<60000 }
        val p=localPoint(r.optDouble("lat"),r.optDouble("lng"))
        if(!p.x.isFinite() || !p.y.isFinite()) return@mapNotNull null
        when(r.optInt("status")){
            1 -> project(id,p,r.optDouble("direct"),r.optDouble("speed"),prev,now)
            2 -> prev
            else -> null
        }
    }
}
