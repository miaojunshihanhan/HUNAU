package com.campusbox.hunau.feature.library

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14.*
import android.opengl.GLES30.*
import android.os.Handler
import android.os.HandlerThread
import android.view.TextureView
import androidx.compose.ui.geometry.Offset
import java.nio.*
import kotlin.math.*

internal class MeshBank(bytes:ByteArray) {
    val parts:List<FloatArray>
    init {
        val b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(b.int==0x314e5548 && b.int==12)
        parts=List(12) {
            val n=b.int
            require(n in 3..b.remaining()/40 && n%3==0)
            FloatArray(n*10).also { b.asFloatBuffer().get(it); b.position(b.position()+n*40) }
        }
    }
}

internal data class Camera(val yaw:Float=-.31f,val pitch:Float=.37f,val zoom:Float=1f,val pan:Offset=Offset.Zero,
                           val pivot:Offset=Offset.Zero,val pivotHeight:Float=0f) {
    val c=cos(yaw); val s=sin(yaw); val u=cos(pitch); val v=sin(pitch)
    fun project(x:Float,y:Float,z:Float)=Offset(c*x+s*z,u*y*-1+v*(c*z-s*x))
}
internal data class Frame(val bank:MeshBank,val map:Layout?,val camera:Camera,val width:Int,val height:Int,
                          val corridor:Boolean,val flat:Boolean,val floor:Int) {
    val scale=camera.zoom*if(map==null) min(width/162f,height/135f*1.28f)
        else min(width,height)/(hypot(map.cols.toFloat(),map.rows.toFloat())+2f)
    // 房间以模型坐标为旋转中心，每帧按新角度重算投影。建筑总览仍使用屏幕平移。
    val shift=if(map==null)camera.pan else camera.project(camera.pivot.x,camera.pivotHeight,camera.pivot.y)*(-scale)
    val center=Offset(width/2f,height/2f)+shift
    fun focused(c:Cell,zoom:Float)=camera.copy(zoom=zoom,pivot=Offset(x(c.x),z(c.x,c.y)),pivotHeight=.48f)
    fun dragged(drag:Offset,zoom:Float):Camera {
        if(map==null)return camera.copy(zoom=zoom,pan=camera.pan*(zoom/camera.zoom)+drag)
        val next=camera.copy(zoom=zoom)
        if(drag==Offset.Zero || scale<=0f)return next
        // 将平移手势逆投影到焦点所在水平面，平移后继续绕当前视野中心旋转。
        val dx=drag.x/scale
        val dz=drag.y/scale/camera.v.coerceAtLeast(.01f)
        val px=(camera.pivot.x-camera.c*dx+camera.s*dz).coerceIn(x(0),x(map.cols))
        val bend=if(corridor)px*px*.06f/map.cols else 0f
        val pz=(camera.pivot.y-camera.s*dx-camera.c*dz).coerceIn(bend-(map.rows+1)/2f,bend+(map.rows-1)/2f)
        return next.copy(pivot=Offset(px,pz))
    }
    fun point(x:Float,y:Float,z:Float)=center+camera.project(x,y,z)*scale
    fun x(i:Int)=i-(map!!.cols+1)/2f
    fun z(i:Int,j:Int)=j-(map!!.rows+1)/2f+if(corridor) x(i)*x(i)*.06f/map.cols else 0f
    fun seat(c:Cell,h:Float=.48f,d:Float=0f)=point(x(c.x),h,z(c.x,c.y)+d)
    fun hit(p:Offset):Cell? {
        fun distance(c:Cell)=minOf((seat(c)-p).getDistance(),(seat(c,.25f,.27f)-p).getDistance(),(seat(c,.4f,-.2f)-p).getDistance())
        return map?.seats?.minByOrNull(::distance)?.takeIf { distance(it)<scale*.54f }
    }
    // 同一面墙共用朝向。外法线指向相机时整面隐藏，门窗和墙角同步切换。
    fun instances(simple:Boolean=false):Array<ArrayList<Float>> {
        val groups=Array(12){ArrayList<Float>()}
        fun put(k:Int,x:Float,y:Float,z:Float,r:Float=0f) { groups[k].apply { add(x);add(y);add(z);add(r) } }
        if(map==null) { put(0,0f,-13f,0f);return groups }
        fun visible(a:Float,b:Float):Boolean {
            val p=point(a,0f,b)
            return p.x in -scale..width+scale && p.y in -scale..height+2*scale
        }
        for(i in 1..map.cols) for(j in 1..map.rows) {
            val a=x(i);val b=z(i,j)
            if(visible(a,b)) put(1,a,0f,b)
        }
        for(o in map.cells){
            val wall=o.wall
            if(wall!=null && !flat && sin(wall.turn)*camera.s-cos(wall.turn)*camera.c>1e-5f)continue
            val a=if(wall==null)x(o.x) else wall.x-(map.cols+1)/2f
            val b=if(wall==null)z(o.x,o.y) else wall.y-(map.rows+1)/2f+if(corridor)a*a*.06f/map.cols else 0f
            if(!visible(a,b)) continue
            val k=when {
                o.num!="" -> if(simple || flat || scale<44) 2 else 3
                "窗" in o.label -> 5
                "木门" in o.label || (o.label=="门" && wall!=null) -> 11
                "门" in o.label -> 6
                "柱" in o.label -> 7
                "绿植" in o.label -> 8
                "桌" in o.label -> 9
                "墙" in o.label -> 4
                else -> 10
            }
            val turn=wall?.turn ?: if((k in 4..6 || k==11) && (o.x==1 || o.x==map.cols))1.570796f else 0f
            put(k,a,wall?.width ?: 0f,b,turn)
        }
        return groups
    }
}

private const val vertex="""#version 300 es
layout(location=0) in vec3 pos;
layout(location=1) in vec3 normal;
layout(location=2) in vec4 paint;
layout(location=3) in vec4 instance;
uniform vec4 camera;
uniform vec4 viewport;
uniform float level;
out vec3 rgb;
void main(){
    float cs=cos(instance.w),sn=sin(instance.w);
    mat3 r=mat3(cs,0.,-sn,0.,1.,0.,sn,0.,cs);
    // 正值用于墙面宽度，建筑模型仍使用负的垂直偏移。
    vec3 local=pos;
    if(instance.y>0.)local.x*=instance.y;
    vec3 a=r*local+vec3(instance.x,min(instance.y,0.),instance.z);
    float x=a.x*camera.x+a.z*camera.y;
    float z=a.z*camera.x-a.x*camera.y;
    gl_Position=vec4(vec2(x,a.y*camera.z-z*camera.w)*viewport.xy+viewport.zw,-(z*camera.z+a.y*camera.w)/(instance.y < 0. ? 96. : 400.),1.);
    float light=.83+dot(r*normal,vec3(-.14,.16,.08));
    rgb=paint.rgb*light;
    if(paint.a==1.)rgb+=.05*camera.z;
    if(level>0. && abs(pos.y-(level*6.-3.))<2.8)rgb=mix(rgb,vec3(.35,.92,.65),.45);
}"""
private const val fragment="""#version 300 es
precision mediump float;
in vec3 rgb;
out vec4 result;
void main(){ result=vec4(rgb,1.); }"""

private class SceneGL(surface:SurfaceTexture) {
    val display=eglGetDisplay(EGL_DEFAULT_DISPLAY)
    var context=EGL_NO_CONTEXT
    var window=EGL_NO_SURFACE
    val buffers=IntArray(13)
    var program=0
    init {
        try {
            check(eglInitialize(display,null,0,null,0))
            val attrs=intArrayOf(EGL_RENDERABLE_TYPE,64,EGL_SURFACE_TYPE,EGL_WINDOW_BIT,
                EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_DEPTH_SIZE,16,EGL_NONE)
            val configs=arrayOfNulls<android.opengl.EGLConfig>(1)
            check(eglChooseConfig(display,attrs,0,configs,0,1,IntArray(1),0))
            context=eglCreateContext(display,configs[0],EGL_NO_CONTEXT,intArrayOf(EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE),0)
            window=eglCreateWindowSurface(display,configs[0],surface,intArrayOf(EGL_NONE),0)
            check(eglMakeCurrent(display,window,window,context))
            program=glCreateProgram()
            for((type,src) in listOf(GL_VERTEX_SHADER to vertex,GL_FRAGMENT_SHADER to fragment)){
                val shader=glCreateShader(type)
                glShaderSource(shader,src);glCompileShader(shader)
                glAttachShader(program,shader);glDeleteShader(shader)
            }
            glLinkProgram(program)
            val status=IntArray(1)
            glGetProgramiv(program,GL_LINK_STATUS,status,0)
            check(status[0]!=0)
            glUseProgram(program)
            glEnable(GL_DEPTH_TEST)
            glGenBuffers(13,buffers,0)
        } catch(e:Exception){ release();throw e }
    }
    private var uploaded=false
    private fun upload(index:Int,values:FloatArray,usage:Int){
        val b=ByteBuffer.allocateDirect(values.size*4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        b.put(values);b.rewind()
        glBindBuffer(GL_ARRAY_BUFFER,buffers[index])
        glBufferData(GL_ARRAY_BUFFER,values.size*4,b,usage)
    }
    fun draw(f:Frame) {
        if(!uploaded){
            f.bank.parts.forEachIndexed { i,v -> upload(i,v,GL_STATIC_DRAW) }
            uploaded=true
        }
        glViewport(0,0,f.width,f.height)
        glClearColor(0f,0f,0f,0f)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        val a=f.camera
        glUniform4f(glGetUniformLocation(program,"camera"),a.c,a.s,a.u,a.v)
        glUniform4f(glGetUniformLocation(program,"viewport"),2*f.scale/f.width,2*f.scale/f.height,
            2*f.shift.x/f.width,-2*f.shift.y/f.height)
        glUniform1f(glGetUniformLocation(program,"level"),if(f.map==null) f.floor.toFloat() else 0f)
        for(i in 0..3)glEnableVertexAttribArray(i)
        f.instances().forEachIndexed { i,list ->
            if(list.isNotEmpty()){
                glBindBuffer(GL_ARRAY_BUFFER,buffers[i])
                glVertexAttribPointer(0,3,GL_FLOAT,false,40,0)
                glVertexAttribPointer(1,3,GL_FLOAT,false,40,12)
                glVertexAttribPointer(2,4,GL_FLOAT,false,40,24)
                upload(12,list.toFloatArray(),GL_STREAM_DRAW)
                glVertexAttribPointer(3,4,GL_FLOAT,false,16,0)
                glVertexAttribDivisor(3,1)
                glDrawArraysInstanced(GL_TRIANGLES,0,f.bank.parts[i].size/10,list.size/4)
            }
        }
        check(glGetError()==GL_NO_ERROR && eglSwapBuffers(display,window))
    }
    fun release(){
        eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT)
        if(window!=EGL_NO_SURFACE) eglDestroySurface(display,window)
        if(context!=EGL_NO_CONTEXT) eglDestroyContext(display,context)
        eglReleaseThread()
        eglTerminate(display)
    }
}

internal class LibraryTexture(ctx:Context,val report:(Boolean)->Unit):TextureView(ctx),TextureView.SurfaceTextureListener {
    private val thread=HandlerThread("LibraryEGL").apply { start() }
    private val queue=Handler(thread.looper)
    private var renderer:SceneGL?=null
    @Volatile private var frame:Frame?=null
    private var surface:SurfaceTexture?=null
    private var failures=0
    private val draw=object:Runnable {
        override fun run(){
            val s=surface ?: return
            val f=frame ?: return
            try{
                val gl=renderer ?: SceneGL(s).also { renderer=it }
                gl.draw(f)
                failures=0
            }catch(e:Exception){
                renderer?.release();renderer=null
                if(++failures<2) queue.postDelayed(this,100)
                else post { report(false) }
            }
        }
    }
    init { isOpaque=false;surfaceTextureListener=this }
    fun show(f:Frame){ frame=f;queue.removeCallbacks(draw);queue.post(draw) }
    override fun onSurfaceTextureAvailable(s:SurfaceTexture,w:Int,h:Int) {
        queue.post { surface=s;failures=0;draw.run() }
    }
    override fun onSurfaceTextureSizeChanged(s:SurfaceTexture,w:Int,h:Int) { queue.post(draw) }
    override fun onSurfaceTextureUpdated(s:SurfaceTexture){ report(true) }
    override fun onSurfaceTextureDestroyed(s:SurfaceTexture):Boolean {
        if(!queue.post { renderer?.release();renderer=null;surface=null;s.release() })return true
        return false
    }
    fun dispose(){
        queue.post { renderer?.release();renderer=null;surface=null }
        thread.quitSafely()
    }
}
