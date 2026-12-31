package com.campusbox.hunau.feature.survey

import com.campusbox.hunau.core.network.*
import com.campusbox.hunau.shared.studentaffairs.StudentClient

import okhttp3.FormBody
import org.json.*

private const val SURVEY = "fwk/wjdc/stu/"
internal const val REF = "https://xgxt.hunau.edu.cn/wap/menu/" + SURVEY + "xs_wjdc"
private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
private fun JSONObject.str(key:String) = if(isNull(key)) "" else optString(key).trim()
// 只重试问卷读取。学工系统偶尔返回空正文或缺少字段的 JSON，重新请求时生成新的时间戳。
internal suspend fun <T> readSurvey(load: () -> T): T = readRequest {
    try {
        load()
    } catch (e: JSONException) {
        throw java.io.IOException("问卷数据不完整", e)
    }
}

internal suspend fun StudentClient.surveys() = readSurvey {
    JSONObject(request("tabledata/"+SURVEY+"xs_wjdc",mapOf(
    "bSortable_0" to "false","bSortable_1" to "false","iSortingCols" to "1","iDisplayStart" to "0",
    "iDisplayLength" to "50","iSortCol_0" to "3","sSortDir_0" to "desc"),referer=REF))
    .getJSONArray("aaData").objects().map { r ->
        SurveyRow(r.str("TASK_TIME_M"),r.str("MC"),r.str("KSSJ"),r.str("JSSJ"),
            listOf("ZT","SHZT","DONE_IND").any { r.str(it).lowercase() in setOf("1","true","y","已提交") })
    }
}

internal suspend fun StudentClient.openPaper(row:SurveyRow):Paper {
    require(row.task.isNotBlank())
    return readSurvey { loadPaper(row) }
}

private fun StudentClient.loadPaper(row:SurveyRow):Paper {
    val data=JSONObject(request("json/"+SURVEY+"ks_sj/sjvo",mapOf("tasktime" to row.task,"busType" to ""),referer=REF))
    val fields=data.getJSONArray("stList").objects().map { q ->
        val options=q.optJSONArray("stxxList")?.objects().orEmpty().map { it.getString("dm") to it.str("mc").ifBlank { it.str("name") } }
        val type=q.str("stType")
        if(type in listOf("1","2") && options.isEmpty()) throw JSONException("问卷选项缺失")
        val answer=q.str("jg")
        val initial=if(options.isEmpty()) listOf(answer) else answer.split(',', '，','、',';','；').map { it.trim() }.filter { it.isNotEmpty() }.map { v ->
            options.find { it.second==v }?.first ?: v
        }
        Question(q.getString("dm"),listOf(q.str("stmc"),q.str("stsm")).filter(String::isNotBlank).joinToString("\n"),
            q.str("btInd")=="1",type=="2",if(type=="4") q.str("txType") else "",options,initial)
    }
    if(fields.isEmpty() || fields.any { it.id.isBlank() } || fields.distinctBy { it.id }.size!=fields.size)
        throw JSONException("问卷题目不完整")
    return Paper(row,data.str("jgM"),data.str("canSubmit").ifBlank { "1" } in listOf("1","true"),fields)
}

internal fun StudentClient.sendPaper(p:Paper,answers:Map<String,List<String>>):Boolean {
    require(p.editable && p.key.isNotBlank())
    // 多选必须保留同名字段，不能用字典合并。
    val body=FormBody.Builder()
    p.fields.forEach { q -> answers[q.id].orEmpty().ifEmpty { listOf("") }.forEach { body.add(q.id,it) } }
    body.add("ks_jgdm",p.key)
    listOf("wzDz","wzZb","wzLy","operationType").forEach { body.add(it,"") }
    return JSONObject(request(SURVEY+"ks_sj/submit",body=body.build(),referer=REF)).getBoolean("result")
}
