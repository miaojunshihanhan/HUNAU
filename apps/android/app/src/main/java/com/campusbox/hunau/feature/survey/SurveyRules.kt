package com.campusbox.hunau.feature.survey

import java.time.*

internal data class SurveyRow(val task:String,val title:String,val start:String,val end:String,val done:Boolean) {
    // 已提交只影响列表标签。截止前仍可载入上次答案重新提交。
    val expired get() = end.isNotBlank() && end.replace('T',' ').take(19) <=
        LocalDateTime.now(ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    val status get() = when {
        done -> 2
        expired -> 3
        else -> 1
    }
}
internal data class Question(val id:String,val title:String,val required:Boolean,val multi:Boolean,
    val kind:String,val choices:List<Pair<String,String>>,val initial:List<String>) {
    fun valid(values:List<String>):Boolean {
        val text=values.firstOrNull().orEmpty().trim()
        if(text.isEmpty()) return !required
        return when {
            choices.isNotEmpty() -> values.all { v -> choices.any { it.first == v } }
            kind=="2" -> text.matches(Regex("[+0-9 -]{6,20}"))
            kind in listOf("3","4") -> runCatching { LocalDate.parse(text) }.isSuccess
            else -> true
        }
    }
}
internal data class Paper(val row:SurveyRow,val key:String,val allowed:Boolean,val fields:List<Question>) {
    val editable get() = allowed && !row.expired
}
