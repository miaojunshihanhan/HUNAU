package com.campusbox.hunau.feature.library

import com.campusbox.hunau.app.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.security.MessageDigest
import java.time.*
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
internal data class Cell(val x:Int,val y:Int,val num:String="",val label:String="",val disabled:Boolean=false)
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
            // 未核实的数字编码只保留为占位，避免把通道画成墙。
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
    return Layout(cells.sortedWith(compareBy(Cell::y,Cell::x)),info.optInt("x"),info.optInt("y"))
}
internal data class Volume(val title:String,val info:String,val params:Map<String,String>)
internal fun Element.field(key:String) = selectFirst("input[name=$key]")?.attr("value").orEmpty()
internal fun Element.lines(css:String) = select(css).joinToString("\n") { it.text() }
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
        val info=if(author!=null && call!=null) listOfNotNull("作者：$author","索书号：$call",isbn?.let { "ISBN：$it" })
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
    fun action(path:String,row:JSONObject) {
        val id=row.getLong("id")
        val room=row.getLong("roomId")
        val num=row.s("seatNum").toIntOrNull()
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
    fun detail(book:Volume):String {
        val doc=Jsoup.parse(fetch("$opac/search/bookDetail",book.params+school+("language" to ""),"$opac/"))
        val text=doc.lines(".catalog p")+"\n"+doc.select(".tableLib .tableCon table").joinToString("\n\n") { it.lines("tr") }
        check(text.isNotBlank()) { "无法读取馆藏详情" }
        return text.trim()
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
