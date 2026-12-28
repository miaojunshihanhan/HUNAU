package com.campusbox.hunau.feature.leave

import kotlin.math.floor

internal data class BusTile(val x:Int,val y:Int,val level:Int) {
    val url get()="https://wprd01.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=2&style=7&x=$x&y=$y&z=$level"
}

// 以米保存视口中心，避免旋转屏幕、切换瓦片级别时累积像素误差。
internal data class BusCamera(val zoom:Double=1.0,val x:Double=0.0,val y:Double=0.0)
internal class BusViewport(val camera:BusCamera,val width:Double,val height:Double,top:Double) {
    val scale=width.coerceAtLeast(1.0)/1000*camera.zoom
    private val middleY=(height+top)/2
    val originX=width/2-camera.x*scale
    val originY=middleY+camera.y*scale

    // fx、fy 是变化前的双指中心，缩放后它应落到新的双指中心。
    fun change(fx:Double,fy:Double,dx:Double,dy:Double,factor:Double):BusCamera {
        val z=(camera.zoom*factor).coerceIn(0.72,4.0)
        val next=scale*z/camera.zoom
        val x=(fx-originX)/scale-(fx+dx-width/2)/next
        val y=(originY-fy)/scale+(fy+dy-middleY)/next
        return BusCamera(z,x.coerceIn(-550.0,550.0),y.coerceIn(-550.0,550.0))
    }

    // 校园原点在高德 16 级瓦片中的坐标，每升一级瓦片边长减半。
    private val level=when { camera.zoom>=3 -> 18; camera.zoom>=1.5 -> 17; else -> 16 }
    private val multiplier=1 shl (level-16)
    val side=539.2*scale/multiplier
    private val left=53354.024505*multiplier-originX/side
    private val north=27417.443387*multiplier-originY/side
    fun pixelX(x:Int)=(x-left)*side
    fun pixelY(y:Int)=(y-north)*side
    val tiles=buildList {
        for(y in floor(north).toInt()..floor(north+height/side).toInt())
            for(x in floor(left).toInt()..floor(left+width/side).toInt()) add(BusTile(x,y,level))
    }
}

internal fun labelStops(selected:Int,zoom:Double):List<Int> {
    val priority=listOf(9,17,0,21,2,6,15,10,4,5,11,16)
    val count=when {
        zoom<.95 -> 2
        zoom<1.35 -> 4
        zoom<1.8 -> 8
        else -> priority.size
    }
    return (listOf(selected)+priority.take(count)).distinct()
}
