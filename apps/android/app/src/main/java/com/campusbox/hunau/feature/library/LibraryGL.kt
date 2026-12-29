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

internal data class Camera(val yaw:Float=-.31f,val pitch:Float=.37f,val zoom:Float=1f,val pan:Offset=Offset.Zero) {
    val c=cos(yaw); val s=sin(yaw); val u=cos(pitch); val v=sin(pitch)
    fun project(x:Float,y:Float,z:Float)=Offset(c*x+s*z,u*y*-1+v*(c*z-s*x))
}
internal data class Frame(val bank:MeshBank,val map:Layout?,val camera:Camera,val width:Int,val height:Int,
                          val corridor:Boolean,val flat:Boolean,val floor:Int) {
    val scale=camera.zoom*if(map==null) min(width/162f,height/135f*1.28f)
        else min(width,height)/(hypot(map.cols.toFloat(),map.rows.toFloat())+2f)
    val center=Offset(width/2f,height/2f)+camera.pan
    fun point(x:Float,y:Float,z:Float)=center+camera.project(x,y,z)*scale
    fun x(i:Int)=i-(map!!.cols+1)/2f
    fun z(i:Int,j:Int)=j-(map!!.rows+1)/2f+if(corridor) x(i)*x(i)*.06f/map.cols else 0f
    fun seat(c:Cell,h:Float=.48f,d:Float=0f)=point(x(c.x),h,z(c.x,c.y)+d)
    fun hit(p:Offset):Cell? {
        fun distance(c:Cell)=minOf((seat(c)-p).getDistance(),(seat(c,.25f,.27f)-p).getDistance(),(seat(c,.4f,-.2f)-p).getDistance())
        return map?.seats?.minByOrNull(::distance)?.takeIf { distance(it)<scale*.54f }
    }
    // 每种网格一次实例绘制。近侧墙体随观察角度降低，保留后侧墙及窗。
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
            val a=x(o.x);val b=z(o.x,o.y)
            if(!visible(a,b)) continue
            val k=when {
                o.num!="" -> if(simple || flat || scale<44) 2 else 3
                "窗" in o.label -> 5
                "木门" in o.label -> 11
                "门" in o.label -> 6
                "柱" in o.label -> 7
                "绿植" in o.label -> 8
                "桌" in o.label -> 9
                "墙" in o.label -> 4
                else -> 10
            }
            val wall=k in 4..6 || k==11
            val low=wall && !flat && camera.c*b-camera.s*a>0
            put(k,a,if(low)1f else 0f,b,if(wall && (o.x==1 || o.x==map.cols)) 1.570796f else 0f)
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
    vec3 a=r*pos+instance.xyz;
    if(instance.y>0.)a.y=pos.y*.24;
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
            2*a.pan.x/f.width,-2*a.pan.y/f.height)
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
