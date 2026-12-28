package com.campusbox.hunau.feature.leave

import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import kotlin.math.*

// 预览以手指划过的画布比例换算旋转角，视角独立于地图航向。
internal data class ShuttleOrbit(val yaw:Double=.55,val tilt:Float=.50f) {
    fun drag(dx:Float,dy:Float)=ShuttleOrbit(yaw-dx*2*PI,(tilt+dy*.7f).coerceIn(.32f,.88f))
}

// 车身坐标原点位于车顶中心，纵向 ±18，横向 ±7.6。各面的路径和渐变只构造一次。
internal class ShuttlePaint {
    private class Part(val path:Path, val ink:Brush, val detail:Boolean)
    private fun part(path:Path,a:Long,b:Long?,detail:Boolean):Part {
        val bounds=path.getBounds()
        val brush=if(b==null) SolidColor(Color(a)) else
            Brush.verticalGradient(listOf(Color(a),Color(b)),bounds.top,bounds.bottom)
        return Part(path,brush,detail)
    }
    private fun box(x:Float,y:Float,w:Float,h:Float,r:Float,a:Long,b:Long?=null,detail:Boolean=false)=
        part(Path().apply { addRoundRect(RoundRect(Rect(x,y,x+w,y+h),CornerRadius(r))) },a,b,detail)
    private fun poly(points:FloatArray,a:Long,b:Long?=null,detail:Boolean=false)=part(Path().apply {
        moveTo(points[0],points[1])
        for(i in 2 until points.size step 2) lineTo(points[i],points[i+1])
        close()
    },a,b,detail)

    private val side=listOf(
        box(-18f, 0f, 36f, 15f, 2.6f, 0xFFFFFFFF, 0xFFC8D1D0),
        box(-17.65f, 0.65f, 35.3f, 8.1f, 1.75f, 0xFF466573, 0xFF152524),
        poly(floatArrayOf(-17f, 1f, -8f, 1f, -12f, 8f, -17f, 8f), 0xFF3F5960),
        poly(floatArrayOf(4f, 1f, 8f, 1f, 4f, 8f, 0f, 8f), 0xFF344E53),
        box(-14.24f, 0.7f, 0.48f, 8f, 0f, 0xFF111C21),
        box(-7.24f, 0.7f, 0.48f, 8f, 0f, 0xFF111C21),
        box(-0.24f, 0.7f, 0.48f, 8f, 0f, 0xFF111C21),
        box(6.76f, 0.7f, 0.48f, 8f, 0f, 0xFF111C21),
        box(13.76f, 0.7f, 0.48f, 8f, 0f, 0xFF111C21),
        box(-17.8f, 9f, 35.6f, 4.1f, 1f, 0xFF087D69, 0xFF056357),
        box(-17.4f, 13.3f, 34.8f, 1.35f, 0.4f, 0xFFB9BFBD, 0xFF889594),
        box(-16f, 13.7f, 32f, 0.22f, 0f, 0xFFE9EEEB, detail=true),
        box(-8.05f, 9.55f, 2.9f, 2.9f, 1.45f, 0xFFE2F5EE),
        box(-7.47f, 10.13f, 1.74f, 1.74f, 0.87f, 0xFF087D69, detail=true),
        poly(floatArrayOf(-7.4f, 11.4f, -6.6f, 10.4f, -5.8f, 11.4f), 0xFFFFFFFF, detail=true),
        box(-4.4f, 11.88f, 8.1f, 0.25f, 0f, 0xFFBBE2D5, detail=true),
        poly(floatArrayOf(4.5f, 11.9f, 4.5f, 11f, 6f, 11f, 6f, 10.2f, 7f, 9.55f, 8f, 10.2f, 8f, 11f, 9.5f, 11f, 9.5f, 11.9f), 0xFFD1E9E3, detail=true),
        box(-14.95f, 11.2f, 6.3f, 6.3f, 3.15f, 0xFF495052),
        box(-14.65f, 11.8f, 5.7f, 5.7f, 2.85f, 0xFF202425),
        box(-13.58f, 12.87f, 3.56f, 3.56f, 1.78f, 0xFFF4F5F2, 0xFF7D888B),
        box(-12.65f, 13.8f, 1.7f, 1.7f, 0.85f, 0xFF4B5557),
        box(-12.18f, 14.27f, 0.76f, 0.76f, 0.38f, 0xFFCFD6D6, detail=true),
        box(8.65f, 11.2f, 6.3f, 6.3f, 3.15f, 0xFF495052),
        box(8.95f, 11.8f, 5.7f, 5.7f, 2.85f, 0xFF202425),
        box(10.02f, 12.87f, 3.56f, 3.56f, 1.78f, 0xFFF4F5F2, 0xFF7D888B),
        box(10.95f, 13.8f, 1.7f, 1.7f, 0.85f, 0xFF4B5557),
        box(11.42f, 14.27f, 0.76f, 0.76f, 0.38f, 0xFFCFD6D6, detail=true),
        // 车尾用竖向红灯，车头用斜风挡、外伸后视镜和暖色前灯，缩小时也保留。
        box(-18.8f, 8.2f, 2.8f, 5.35f, 1.05f, 0xFF952934),
        box(-18.65f, 8.3f, 2.2f, 3.9f, 0.9f, 0xFFFF6950, 0xFFE32325),
        box(-18.4f, 11.95f, 1.85f, 0.7f, 0.25f, 0xFFFFC49A),
        box(-17.1f, 1.05f, 3.2f, 0.96f, 0.42f, 0xFFFF5845),
        poly(floatArrayOf(10.1f, 0.35f, 16f, 0.35f, 18.3f, 4.3f, 19.8f, 9.1f, 19.8f, 12.6f, 18.4f, 14.3f, 15f, 14.3f, 15f, 9.1f, 10.1f, 9.1f), 0xFFFAFCF9, 0xFFCFDCDC),
        poly(floatArrayOf(11f, 0.9f, 15.55f, 0.9f, 18.9f, 8.6f, 11f, 8.6f), 0xFF16323E),
        poly(floatArrayOf(11.85f, 1.6f, 15.2f, 1.6f, 17.8f, 7.8f, 11.85f, 7.8f), 0xFF70C4D3, 0xFF274654),
        poly(floatArrayOf(11.9f, 1.65f, 14.6f, 1.65f, 12.5f, 7.75f, 11.9f, 7.75f), 0xFFA0D8DA),
        box(16.3f, 5.7f, 4.65f, 0.85f, 0.4f, 0xFF1C2B30),
        box(19.4f, 3.25f, 1.95f, 3.8f, 0.85f, 0xFF354B50, 0xFF10272F),
        box(15.6f, 10f, 4.9f, 2.45f, 1.05f, 0xFFD38828),
        box(16.05f, 10.2f, 4.3f, 1.65f, 0.74f, 0xFFFFF5A6),
        box(17f, 10.4f, 3f, 0.78f, 0.32f, 0xFFFFFFFF)
    )

    private val nose=listOf(
        box(-7.6f, 0f, 15.2f, 15f, 3.1f, 0xFFFFFFFF, 0xFFC8D1D0),
        box(-7.15f, 0.65f, 14.3f, 8.3f, 2.25f, 0xFF466573, 0xFF152524),
        poly(floatArrayOf(-6f, 1.7f, 1f, 1.7f, -3.3f, 8f, -6f, 8f), 0xFF39525B),
        box(-6.45f, 0.9f, 12.9f, 2.1f, 0.98f, 0xFF111C20),
        box(-4.6f, 1.4f, 9.4f, 0.92f, 0.3f, 0xFF268798),
        box(-4.3f, 1.65f, 8.8f, 0.42f, 0.2f, 0xFF52E4E8),
        box(-6.4f, 8f, 12.8f, 0.45f, 0.2f, 0xFF0E1A1C, detail=true),
        box(-0.58f, 9.17f, 1.16f, 1.16f, 0.58f, 0xFF26619A),
        box(-1f, 10.7f, 2f, 1f, 0.42f, 0xFF202425),
        box(-1.8f, 12.93f, 3.6f, 1.42f, 0.2f, 0xFF52857B),
        poly(floatArrayOf(-6.85f, 9.5f, -6.85f, 12.2f, -4f, 12.1f, -3.4f, 11.25f, -3.8f, 10.7f), 0xFF172326),
        box(-6.32f, 10.18f, 1.74f, 1.74f, 0.87f, 0xFFFCF6DD),
        box(-5.86f, 10.64f, 0.82f, 0.82f, 0.41f, 0xFFB4C3C4, detail=true),
        box(-8.85f, 5.8f, 2.2f, 0.38f, 0.14f, 0xFF192325),
        box(-9.45f, 3f, 1.3f, 3.2f, 0.65f, 0xFF273338, 0xFF11191B),
        poly(floatArrayOf(6.85f, 9.5f, 6.85f, 12.2f, 4f, 12.1f, 3.4f, 11.25f, 3.8f, 10.7f), 0xFF172326),
        box(4.58f, 10.18f, 1.74f, 1.74f, 0.87f, 0xFFFCF6DD),
        box(5.04f, 10.64f, 0.82f, 0.82f, 0.41f, 0xFFB4C3C4, detail=true),
        box(6.65f, 5.8f, 2.2f, 0.38f, 0.14f, 0xFF192325),
        box(8.15f, 3f, 1.3f, 3.2f, 0.65f, 0xFF273338, 0xFF11191B)
    )

    private val rear=listOf(
        box(-7.6f, 0f, 15.2f, 15f, 2.8f, 0xFFFFFFFF, 0xFFC8D1D0),
        box(-7f, 0.7f, 14f, 7.7f, 2.1f, 0xFF526B70, 0xFF152524),
        box(-2f, 0.95f, 4f, 0.55f, 0.25f, 0xFFEE533B),
        box(-7.3f, 8.8f, 14.6f, 3.3f, 0.2f, 0xFF098B76, 0xFF076954),
        box(-1.8f, 12.8f, 3.6f, 1.4f, 0.2f, 0xFF52857B),
        box(-7.02f, 9.3f, 1.44f, 4f, 0.6f, 0xFF982D23),
        box(-6.85f, 9.55f, 1.1f, 1.8f, 0.4f, 0xFFFF5845),
        box(5.58f, 9.3f, 1.44f, 4f, 0.6f, 0xFF982D23),
        box(5.75f, 9.55f, 1.1f, 1.8f, 0.4f, 0xFFFF5845)
    )

    private val roof=listOf(
        box(-18f, -7.6f, 36f, 15.2f, 4.5f, 0xFFC3D0D1, 0xFFA9B9BC),
        box(-17.6f, -7.24f, 35.2f, 14.48f, 4.25f, 0xFFFFFFFF, 0xFFF4F5F2),
        box(-16.8f, -6.24f, 33.6f, 12.48f, 3.8f, 0xFFF4F5F2, 0xFFFFFFFF),
        box(-13.5f, -6f, 27f, 0.5f, 0.25f, 0xFFE2E8E7, detail=true),
        box(-13.5f, 5.5f, 27f, 0.5f, 0.25f, 0xFFCEDBDB, detail=true)
    )

    private val unit=listOf(
        box(-3.85f, -4.7f, 7.7f, 9.4f, 2.2f, 0xFFB6BBB3),
        box(-3.8f, -4.6f, 7.6f, 9.2f, 2.1f, 0xFFFCF8E8, 0xFFE8E3CD),
        box(-2.55f, -2.55f, 5.1f, 5.1f, 2.55f, 0xFFC8C8B9),
        box(-1.98f, -1.98f, 3.96f, 3.96f, 1.98f, 0xFFE5E2CE),
        box(-1.35f, -1.15f, 2.7f, 0.3f, 0.12f, 0xFF9FA79F, detail=true),
        box(-1.35f, -0.15f, 2.7f, 0.3f, 0.12f, 0xFF9FA79F, detail=true),
        box(-1.35f, 0.85f, 2.7f, 0.3f, 0.12f, 0xFF9FA79F, detail=true)
    )

    private val number=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textAlign=android.graphics.Paint.Align.CENTER
        isFakeBoldText=true
        color=android.graphics.Color.WHITE
    }
    private val school=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textSize=14.8f
        textAlign=android.graphics.Paint.Align.CENTER
        color=android.graphics.Color.WHITE
    }
    private val parked=ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(.48f) })
    private val matrix=Matrix()
    private val shade=Color(0xFF152524)
    private val shadow=listOf(
        box(-19f,-8.6f,38f,17.2f,6f,0x10202B32),
        box(-18f,-7.6f,36f,15.2f,5f,0x1C202B32),
        box(-16.5f,-6.6f,33f,13.2f,4f,0x26202B32))
    // 车顶与底盘之间用同一圆角截面过渡，斜向看也不会露出两个平面之间的缝。
    private val bumper=listOf(box(-17.5f,-7.25f,35f,14.5f,4.4f,0xFF97A6A6))
    private val shell=listOf(box(-18f,-7.6f,36f,15.2f,4.5f,0xFFF4F5F2,0xFFBCCBCD))
    private val window=listOf(box(-17.9f,-7.5f,35.8f,15f,4.4f,0xFF253B40,0xFF182729))

    fun draw(scope:DrawScope,center:Offset,bus:Shuttle,angle:Double,zoom:Double,selected:Boolean,orbit:ShuttleOrbit?=null)=with(scope){
        val tilt=orbit?.tilt ?: .6f
        val lift=if(orbit==null) 1f else sqrt(1f-tilt*tilt)/.8f
        val scale=if(orbit!=null) min(size.width/46f,size.height/(24*lift+42*tilt)) else density*(1+((zoom-1)/3).coerceIn(0.0,1.0)*.21).toFloat()
        // 先补偿俯视压缩，使投影后的纵轴始终沿道路切线。地面横轴与纵轴共用同一投影。
        val yaw=orbit?.yaw ?: atan2(sin(angle),cos(angle)*.6)
        val c=cos(yaw).toFloat()
        val s=sin(yaw).toFloat()
        val u=Offset(c,tilt*s)
        val v=Offset(-s,tilt*c)*1.08f
        val top=Offset(0f,-7.5f*lift)
        val down=Offset(0f,lift)
        val filter=if((bus.parked || bus.waiting)) parked else null
        fun face(parts:List<Part>,p:Offset,x:Offset,y:Offset,dark:Float=0f){
            matrix[0,0]=x.x;matrix[0,1]=x.y
            matrix[1,0]=y.x;matrix[1,1]=y.y
            matrix[3,0]=p.x;matrix[3,1]=p.y
            withTransform({ transform(matrix) }) {
                for(part in parts) if(!part.detail || zoom>=1.5)
                    drawPath(part.path,part.ink,colorFilter=filter)
                if(parts===side && zoom>=1.5 && abs(c)>.25f) {
                    scale(c.sign*.1f,.1f,Offset(-.4f,11f)) {
                        drawContext.canvas.nativeCanvas.drawText("湖南农业大学",-.4f,16.5f,school)
                    }
                }
                if(dark>0f) drawPath(parts.first().path,shade,alpha=dark)
            }
        }
        withTransform({ translate(center.x,center.y);scale(scale,scale,Offset.Zero) }){
            if(selected) drawCircle(Color(0x6415C788),22f,Offset.Zero,style=Stroke(3f))
            face(shadow,Offset(.8f,9.7f*lift),u,v)
            face(bumper,top+down*15f,u,v)
            for(i in 14 downTo 1) {
                face(if(i in 2..8) window else shell,top+down*i.toFloat(),u,v)
            }
            if(abs(c)>.001f) face(side,top+v*(7.6f*c.sign),u*.88f,down,.09f*(1-s*c.sign))
            if(abs(s)>.001f) face(if(s>0) nose else rear,top+u*(18f*s.sign),v*.88f,down,.07f*(1+c*s.sign))
            face(roof,top,u,v)
            for(i in -1..1 step 2) {
                val base=top+u*(i*10.6f)
                face(unit,base,u,v,.28f)
                face(unit,base-down*1.25f,u,v)
            }
            // 两台空调之间留出车顶号牌，文字使用屏幕坐标，避免转弯时倒置。
            val label=bus.id.toString()
            number.textSize=7.25f
            number.textSize*=min(1f,9.2f/number.measureText(label))
            val w=max(4.1f,number.measureText(label)/2+1.15f)
            val radius=CornerRadius(3.5f)
            drawRoundRect(Color(0xFFFDFBF6),top-Offset(w+.38f,4.32f),Size(w*2+.76f,8.64f),radius)
            val red=if((bus.parked || bus.waiting)) Color(0xFFB55C52) else Color(0xFFD94636)
            drawRoundRect(if(bus.direction==0) Color(0xFF68747A) else red,top-Offset(w,3.94f),Size(w*2,7.88f),radius)
            drawContext.canvas.nativeCanvas.drawText(label,0f,top.y-(number.ascent()+number.descent())/2,number)
        }
    }
}
