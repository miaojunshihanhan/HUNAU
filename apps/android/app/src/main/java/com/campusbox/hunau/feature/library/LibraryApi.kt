package com.campusbox.hunau.feature.library

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.security.MessageDigest
import java.time.*
import kotlin.math.*
import java.time.format.DateTimeFormatter

internal val china = ZoneId.of("Asia/Shanghai")
internal fun clock(value:String) = value.toLongOrNull()?.let {
    Instant.ofEpochMilli(it).atZone(china).format(DateTimeFormatter.ofPattern("HH:mm"))
} ?: value.take(5).takeIf { it.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")) }.orEmpty()

internal fun JSONObject.s(key:String) = if(isNull(key)) "" else optString(key).trim()
internal fun JSONObject.rows(key:String):List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return List(array.length()) { array.getJSONObject(it) }
}
internal val JSONObject.place get() = listOf("firstLevelName","secondLevelName","thirdLevelName")
    .map { s(it) }.filter(String::isNotBlank).joinToString(" · ")

internal data class Slot(val day:String,val start:String,val end:String) {
    val fields get() = mapOf("day" to day,"startTime" to start,"endTime" to end)
    override fun toString() = "$day  $start–$end"
}
internal data class WallPart(val x:Float,val y:Float,val turn:Float,val width:Float)
internal data class Cell(val x:Int,val y:Int,val num:String="",val label:String="",val disabled:Boolean=false,val wall:WallPart?=null)
internal data class Layout(val cells:List<Cell>,val cols:Int,val rows:Int) {
    val seats = cells.filter { it.num.isNotBlank() }
    val valid = seats.isNotEmpty() && cells.all { it.x in 0..cols && it.y in 0..rows } &&
        cols in 1..500 && rows in 1..500 && seats.distinctBy { it.x to it.y }.size == seats.size
}
internal fun parseLayout(data:JSONObject,used:Set<String>):Layout {
    val info = data.optJSONObject("otherDatas") ?: JSONObject()
    val config = info.optJSONArray("config") ?: runCatching { JSONArray(info.s("config")) }.getOrNull()
    val cells = buildList {
        if(config!=null) for(i in 0 until config.length()) {
            val o = config.optJSONObject(i) ?: continue
            // 数字编码先作为设施收集，等坐标齐全后再判断外围墙线。
            val x=o.optInt("x",-1); val y=o.optInt("y",-1)
            if(x !in 0..info.optInt("x") || y !in 0..info.optInt("y"))continue
            val label=listOf("label","name","typeName","type").map { o.s(it) }.firstOrNull { it.isNotBlank() && it.toIntOrNull()==null }
            add(Cell(x,y,label=when(label?.lowercase()){
                "wall"->"墙"
                "door","entrance","exit"->"门"
                "window"->"窗"
                "column","pillar"->"柱"
                null->"设施"
                else->label
            }))
        }
        for(o in data.rows("seatDatas")) {
            val n = o.s("seatNum")
            if(n.isNotEmpty()) add(Cell(o.optInt("x",-1),o.optInt("y",-1),n,
                if(n.trimStart('0') in used) "已占用" else "",o.optInt("reserveStatus")!=0))
        }
    }
    return Layout(roomBoundary(cells,info.optInt("x"),info.optInt("y")).sortedWith(compareBy(Cell::y,Cell::x)),info.optInt("x"),info.optInt("y"))
}
private typealias Point=Pair<Int,Int>
// 沿房间轮廓分面，统一处理斜墙、门洞和墙角。
internal fun roomBoundary(cells:List<Cell>,cols:Int,rows:Int):List<Cell> {
    val seats=cells.filter { it.num.isNotEmpty() }
    if(cols !in 3..500 || rows !in 3..500 || seats.isEmpty() ||
        cells.any { it.x !in 0..cols || it.y !in 0..rows })return cells
    val occupied=seats.mapTo(mutableSetOf()) { it.x to it.y }
    val fixtures=mutableMapOf<Pair<Int,Int>,Cell>()
    for(c in cells) {
        val p=c.x to c.y
        if(c.num.isNotEmpty() || p in occupied)continue
        // 同一位置可能同时下发数字占位和门的名称，保留明确的门。
        if(p !in fixtures || "门" in c.label || fixtures[p]?.label=="设施")fixtures[p]=c
    }
    // 用座位和设施的凸包确定外沿方向。保留原始坐标用于判断门洞，不把座位填成墙。
    fun cross(a:Point,b:Point,c:Point)=(b.first-a.first)*(c.second-a.second)-(b.second-a.second)*(c.first-a.first)
    fun chain(points:List<Point>):List<Point>{
        val out=mutableListOf<Point>()
        for(p in points){
            while(out.size>=2 && cross(out[out.lastIndex-1],out.last(),p)<=0)out.removeAt(out.lastIndex)
            out.add(p)
        }
        return out.dropLast(1)
    }
    val points=(fixtures.keys+occupied).sortedWith(compareBy<Point>{it.first}.thenBy{it.second})
    val hull=(chain(points)+chain(points.asReversed())).toMutableList()
    if(hull.size<3)return cells
    // 栅格斜线可能呈阶梯状，将偏离直线不足一格的短折线合成一面。
    while(hull.size>3){
        val cut=hull.indices.firstOrNull { i ->
            val a=hull[(i+hull.lastIndex)%hull.size];val b=hull[i];val c=hull[(i+1)%hull.size]
            abs(cross(a,b,c))<=.8*hypot((c.first-a.first).toDouble(),(c.second-a.second).toDouble())
        } ?: break
        hull.removeAt(cut)
    }
    // 从凸包顶点沿设施追踪内凹墙。门洞只用于连接路径，保留空格以便稍后按宽度配门。
    val corners=hull.toSet()
    fun trace(a:Point,b:Point):List<Point>{
        if(a !in fixtures || b !in fixtures)return listOf(a)
        val n=max(abs(a.first-b.first),abs(a.second-b.second))
        val queue=mutableListOf(a)
        val prev=mutableMapOf(a to a)
        var head=0
        while(head<queue.size && b !in prev && head<8*n){
            val p=queue[head++]
            val before=queue.size
            for(u in -1..1)for(v in -1..1){
                val q=p.first+u to p.second+v
                if(q in prev || q !in fixtures || (q!=b && q in corners))continue
                // 有直角邻居时不抄对角线，保留拐点本身。
                if(u!=0 && v!=0 && ((p.first to q.second) in fixtures || (q.first to p.second) in fixtures))continue
                prev[q]=p;queue.add(q)
            }
            // 优先顺着实体墙转弯。仅在断头处沿来向找对齐的下一段，避免跨过凹口在外沿造门。
            if(queue.size!=before || p==a)continue
            val previous=prev.getValue(p)
            val u=(p.first-previous.first).sign
            val v=(p.second-previous.second).sign
            for(step in 2..n){
                val q=p.first+u*step to p.second+v*step
                if(q.first !in 0..cols || q.second !in 0..rows || q in occupied || q in corners || q in prev)break
                if(q !in fixtures)continue
                if((q.first+u to q.second+v) in fixtures){
                    prev[q]=p
                    queue.add(q)
                }
                break
            }
        }
        if(b !in prev)return listOf(a)
        val path=mutableListOf(b)
        while(path.last()!=a)path.add(prev.getValue(path.last()))
        if(path.size>3*n+1)return listOf(a)
        path.reverse()
        val bends=mutableListOf<Point>()
        fun simplify(lo:Int,hi:Int){
            val p=path[lo];val q=path[hi]
            val mid=(lo+1 until hi).maxByOrNull { abs(cross(p,q,path[it])) }
            if(mid!=null && abs(cross(p,q,path[mid]))>.9*hypot((q.first-p.first).toDouble(),(q.second-p.second).toDouble())){
                simplify(lo,mid);simplify(mid,hi)
            }else bends.add(p)
        }
        simplify(0,path.lastIndex)
        return bends
    }
    val contour=hull.indices.flatMap { trace(hull[it],hull[(it+1)%hull.size]) }
    data class Side(val start:Point,val dx:Int,val dy:Int,val n:Int,val length:Float,
                    val samples:List<List<Point>>,val doors:Set<Int>,val solid:Boolean)
    val sides=contour.mapIndexed { index,a ->
        val b=contour[(index+1)%contour.size]
        val dx=b.first-a.first;val dy=b.second-a.second
        val n=max(abs(dx),abs(dy))
        val length=hypot(dx.toFloat(),dy.toFloat())
        val samples=(0..n).map { i ->
            val x=a.first+dx*i.toFloat()/n;val y=a.second+dy*i.toFloat()/n
            (-1..1).map { d ->
                if(abs(dx)>=abs(dy)) x.roundToInt() to y.roundToInt()+d
                else x.roundToInt()+d to y.roundToInt()
            }.filter { p -> p in fixtures && p.first in min(a.first,b.first)..max(a.first,b.first) &&
                p.second in min(a.second,b.second)..max(a.second,b.second) && abs(cross(a,b,p))<length*.99f }
        }
        // 长门洞两端各有连续墙段时，不能仅因空格过半而漏掉这些门。
        val anchored=n>=4 && listOf(0,1,n-1,n).all { samples[it].isNotEmpty() }
        val solid=samples.first().isNotEmpty() && samples.last().isNotEmpty() &&
            (anchored || samples.count { it.isNotEmpty() }*2>=n+1) && (0..n).none {
                (a.first+(dx*it.toFloat()/n).roundToInt() to a.second+(dy*it.toFloat()/n).roundToInt()) in occupied
            }
        val doors=samples.indices.filterTo(mutableSetOf()){ i ->
            (solid && samples[i].isEmpty()) || samples[i].any { "门" in fixtures.getValue(it).label }
        }
        Side(a,dx,dy,n,length,samples,doors,solid)
    }
    val result=fixtures.toMutableMap()
    val panels=mutableListOf<Cell>()
    for(side in sides)with(side){
        if(samples.count { it.isNotEmpty() }<3 && !(solid && n==1))return@with
        // 方向相反且门洞投影落在墙面内时才开窗。单窗、双窗、三联窗穿插，刷新和旋转时保持原位。
        val windows=solid && doors.isEmpty() && sides.any { other ->
            dx*other.dx+dy*other.dy < -.9f*length*other.length && other.doors.any { j ->
                val u=other.start.first-start.first+other.dx*j.toFloat()/other.n
                val v=other.start.second-start.second+other.dy*j.toFloat()/other.n
                u*dx+v*dy in 0f..length*length
            }
        }
        val turn=atan2(-dy.toFloat(),dx.toFloat())
        val bays="窗窗墙窗墙窗窗窗墙墙窗窗墙窗窗窗墙窗墙墙窗窗墙窗墙窗窗窗墙"
        var paired=-1
        for(i in 0..n){
            if(i==paired)continue
            if(samples[i].isEmpty() && i !in doors)continue
            // 仅合并同一墙面连续的两个门格，奇数个时最后一个仍为单门。
            val double=i in doors && (i+1) in doors && i>0 && i+1<n
            val last=if(double)i+1 else i
            if(double)paired=last
            for(j in i..last)samples[j].forEach { result.remove(it) }
            // 两面墙在同一个角点各占半格，斜向按实际距离拉伸，避免出现缝隙。
            val from=if(i==0 && solid)0f else i-.5f
            val to=if(last==n && solid)n.toFloat() else last+.5f
            val t=(from+to)/(2*n)
            val part=WallPart(start.first+dx*t,start.second+dy*t,turn,length*(to-from)/n)
            val label=when {
                double -> "双开门"
                i in doors -> "门"
                windows && i in 1 until n && bays[(i-1)%bays.length]=='窗' -> "窗"
                else -> "墙"
            }
            panels.add(Cell(start.first+(dx*i.toFloat()/n).roundToInt(),
                start.second+(dy*i.toFloat()/n).roundToInt(),label=label,wall=part))
        }
    }
    return result.values+panels+seats
}

internal data class Volume(val title:String,val info:String,val params:Map<String,String>)
internal fun Element.field(key:String) = selectFirst("input[name=$key]")?.attr("value").orEmpty()
internal data class BookDetail(val fields:List<Pair<String,String>>,val copies:List<List<Pair<String,String>>>)
internal fun bookDetail(doc:Element):BookDetail {
    val fields=doc.select(".catalog p").mapNotNull { p ->
        val raw=p.text().trim()
        val split=raw.indexOfAny(charArrayOf('：',':'))
        when {
            raw.isBlank() -> null
            split in 1..16 && split<raw.lastIndex -> raw.substring(0,split) to raw.substring(split+1).trim()
            else -> "" to raw
        }
    }
    val copies=buildList {
        for(table in doc.select(".tableLib .tableCon table")){
            var headers=emptyList<String>()
            for(row in table.select("tr")){
                val columns=row.select("th,td").map { it.text().trim() }
                if(columns.isNotEmpty() && (row.select("td").isEmpty() ||
                    (headers.isEmpty() && columns.count { it in listOf("馆藏地","条码号","索书号","状态","馆藏状态","馆藏位置") }>=2))){
                    headers=columns
                    continue
                }
                // 无表头或合并单元格无法可靠对齐时，按原文展示整行。
                val values=if(headers.isNotEmpty() && headers.size==columns.size)
                    headers.zip(columns).filter { it.second.isNotBlank() }
                else listOf("" to row.text()).filter { it.second.isNotBlank() }
                if(values.isNotEmpty())add(values)
            }
        }
    }
    check(fields.isNotEmpty() || copies.isNotEmpty()) { "无法读取馆藏详情" }
    return BookDetail(fields,copies)
}
internal fun catalog(html:String):Pair<List<Volume>,Int> {
    val doc=Jsoup.parse(html)
    val total=Regex("""共\s*(\d+)\s*条""").find(doc.text())?.groupValues?.get(1)?.toIntOrNull()
    val rows=doc.select(".list ul li").map { el ->
        val title=el.field("title").ifBlank { el.select(".title").text() }
        val fields=listOf("detailParam","mainKey","author","publisher").associateWith(el::field)
        // 部分馆藏行的字段整体错位，只有综合信息保留了正确顺序。
        val lines=el.select(".detail p").eachText()
        val raw=lines.firstOrNull { it.startsWith("信息：") }.orEmpty().removePrefix("信息：")
        val words=raw.split(Regex("\\s+"))
        val author=words.firstOrNull { it.endsWith("著") || it.endsWith("编") || it.endsWith("译") }
        val call=words.firstOrNull { it.matches(Regex("[A-Za-z][^/]*?/\\S+")) }
        val isbn=words.firstOrNull { it.replace("-","").matches(Regex("(?:\\d{9}|\\d{12})[0-9Xx]")) }
        val info=if(author!=null && call!=null) listOfNotNull("作者：$author",fields["publisher"]?.takeIf { it.contains("出版社") }?.let { "出版：$it" },"索书号：$call",isbn?.let { "ISBN：$it" })
            else lines.filterNot { it.startsWith("信息：") }.ifEmpty { lines }
        Volume(title,info.joinToString("\n"),fields+("title" to title))
    }
    check(rows.isNotEmpty() || total==0 || doc.text().contains("没有找到")) { "无法识别馆藏结果" }
    return rows to (total ?: rows.size)
}
private const val office="https://office.chaoxing.com"
private const val fid="4dc85b11270eab26"
private const val front="$office/front/third/apps/seat/"
private const val indexUrl="${front}index?fidEnc=$fid"
private const val liveUrl="${front}live/select?deptIdEnc=$fid"
private const val opac="https://superlib.hunau.edu.cn"
private val school=mapOf("schoolid" to "193","xc" to "3")

internal class LibraryApi(session:CampusSession) {
    private val client=appHttpClientBuilder(session).cookieJar(session).followRedirects(false)
        .retryOnConnectionFailure(false).build()

    // 写操作不能在重新认证后自动重放。
    private val once=appHttpClientBuilder().cookieJar(session).followRedirects(false)
        .retryOnConnectionFailure(false).build()
    private fun fetch(url:String,form:Map<String,String>?=null,ref:String=indexUrl,write:Boolean=false):String {
        var target=url.toHttpUrl()
        repeat(8) {
            if(!target.isHttps || target.host !in setOf("office.chaoxing.com","superlib.hunau.edu.cn"))
                throw SessionExpired()
            val req=Request.Builder().url(target).header("Referer",ref)
                .header("User-Agent","Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Mobile Safari/537.36")
            if(target.encodedPath.startsWith("/data/")) req.header("X-Requested-With","XMLHttpRequest").header("Origin",office)
            if(form!=null && it==0) req.post(FormBody.Builder().apply { form.forEach { (k,v)->add(k,v) } }.build())
            (if(write) once else client).newCall(req.build()).execute().use { res ->
                if(res.isRedirect && !write) target=target.resolve(res.header("Location").orEmpty()) ?: throw SessionExpired()
                else {
                    if(res.code==401 || res.code==403) throw SessionExpired()
                    if(!res.isSuccessful) throw ServiceHttpError(res.code)
                    val text=res.body?.string().orEmpty().trim()
                    if(text.startsWith("<") && ("[501001]" in text || "passport2.chaoxing.com" in text ||
                            "showLogin" in target.encodedPath)) throw SessionExpired()
                    return text
                }
            }
        }
        throw SessionExpired()
    }
    private fun seat(path:String,form:Map<String,String>?=null,ref:String=indexUrl,write:Boolean=false):JSONObject {
        val raw=fetch("$office/data/apps/seat/$path",form,ref,write)
        if(raw.startsWith("<")) throw SessionExpired()
        val obj=JSONObject(raw)
        check(obj.optBoolean("success")) { obj.s("msg").ifBlank { obj.s("message") }.ifBlank { "图书馆服务未确认操作" } }
        return obj.optJSONObject("data") ?: JSONObject()
    }
    fun index():JSONObject {
        fetch(indexUrl)
        return seat("index?fidEnc=$fid&r="+System.currentTimeMillis())
    }
    fun rooms(day:String)=seat("room/list?time=&cpage=1&pageSize=100&firstLevelName=&secondLevelName=&thirdLevelName=&day=$day&deptIdEnc=$fid",
        ref="${front}list?deptIdEnc=$fid").rows("seatRoomList")
    fun history(cursor:String)=seat("reservelist?indexId=$cursor&pageSize=20&type=-1&fidEnc=$fid&showQrCode=0")
    private fun select(id:String,day:String)="${front}select?deptIdEnc=$fid&id=$id&day=$day&backLevel=2&fidEnc=$fid"
    private fun used(id:String,t:Slot):Set<String> {
        val window=seat("room/reserve-window/check?roomId=$id&day=${t.day}&deptIdEnc=$fid&fidEnc=$fid")
        check(listOf("open","canReserve","isOpen","allowed").none { window.s(it)=="false" }) { "当前未开放预约" }
        val rows=seat("getusedseatnums",t.fields+mapOf("roomId" to id,"fidEnc" to fid),select(id,t.day))
            .getJSONArray("seatReserves")
        return List(rows.length()) { (rows.optJSONObject(it)?.s("seatNum") ?: rows.getString(it)).trimStart('0') }.toSet()
    }
    // 缓存只保留坐标和固定设施，占用状态每次进入选座重新请求。
    private val cache=java.util.concurrent.ConcurrentHashMap<String,JSONObject>()
    fun grid(id:String,day:String,t:Slot?=null):Layout {
        val data=cache[id] ?: seat("seatgrid/roomid?roomId=$id&fidEnc=$fid",ref=select(id,day)).also {
            if(it.rows("seatDatas").isNotEmpty()) cache[id]=it
        }
        return parseLayout(data,if(t==null) emptySet() else used(id,t))
    }
    fun live()=seat("getstartendtime",mapOf("deptIdEnc" to fid),liveUrl)
    fun match(filter:Map<String,String>,t:Slot):JSONObject {
        val base=mapOf("deptIdEnc" to fid)
        val live=seat("getstartendtime",base,liveUrl)
        check(live.s("ymd").ifBlank { live.s("day") }==t.day &&
            t.start>=clock(live.s("startTime")) && t.end<=clock(live.s("endTime"))) { "请选择今天开放时段内的时间" }
        return seat("getseatinfo",base+filter+mapOf("startTime" to t.start,"endTime" to t.end),liveUrl)
            .optJSONObject("matchReserve") ?: error("暂无匹配座位")
    }
    fun reserve(id:String,n:String,t:Slot,quick:Boolean) {
        check(n.isNotBlank() && n.trimStart('0') !in used(id,t)) { "座位已占用，请刷新" }
        val ref=if(quick) liveUrl else select(id,t.day)
        val token=Jsoup.parse(fetch(ref)).select("input#submit_enc").attr("value")
        check(token.isNotBlank()) { "预约页面已失效，请刷新" }
        val fields=t.fields.toMutableMap()
        fields.putAll(mapOf("seatNum" to n,"roomId" to id,"captcha" to "","wyToken" to ""))
        if(!quick) fields["deptIdEnc"]=fid
        // 超星要求按字段名排序，快速预约使用独立的页面凭据。
        val raw=fields.toSortedMap().entries.joinToString("") { "[${it.key}=${it.value}]" }+"[$token]"
        fields["enc"]=MessageDigest.getInstance("MD5").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
        seat("submit",fields,ref,true)
    }
    fun action(path:String,row:BookingRecord) {
        val id=row.id.toLong()
        val room=row.roomId.toLong()
        val num=row.number.toIntOrNull()
        val ref=if(path=="sign" && num!=null)
            "$office/front/apps/seat/code?id=$room&seatNum=$num&num=${num.toString().padStart(3,'0')}&reserveId=$id&room=$room&signType=1"
            else indexUrl
        seat("$path?id=$id",ref=ref,write=true)
    }
    fun search(keyword:String,type:String,page:Int):Pair<List<Volume>,Int> {
        val url="$opac/search/searchList".toHttpUrl().newBuilder()
        (school+mapOf("kw" to keyword,"searchtype" to type,"pageIndex" to "$page","doctype" to "","pagingParam" to "{}"))
            .forEach { (k,v)->url.addQueryParameter(k,v) }
        return catalog(fetch(url.build().toString(),ref="$opac/"))
    }
    fun detail(book:Volume):BookDetail {
        val doc=Jsoup.parse(fetch("$opac/search/bookDetail",book.params+school+("language" to ""),"$opac/"))
        return bookDetail(doc)
    }
}
internal fun floorNumber(name:String):Int {
    val token=Regex("-?[0-9]+|[一二三四五六七八九十两]+").find(name)?.value ?: return Int.MAX_VALUE
    fun digit(c:Char?)=if(c=='两')2 else "零一二三四五六七八九".indexOf(c ?: '零').coerceAtLeast(0)
    val n=token.toIntOrNull() ?: if('十' in token)
        digit(token.substringBefore("十").firstOrNull()).coerceAtLeast(1)*10+digit(token.substringAfter("十").firstOrNull())
        else digit(token.first())
    return if(name.startsWith("B",true) || "地下" in name || "负" in name) -n else n
}
internal fun List<String>.preferredFloor()=firstOrNull { floorNumber(it)==2 } ?: minByOrNull(::floorNumber).orEmpty()
