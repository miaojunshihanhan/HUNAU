package com.campusbox.hunau.feature.library

import java.time.*

internal fun validRange(start:String,end:String,minHours:Double,maxHours:Double,pauses:List<Pair<String,String>>):Boolean {
    if(start.isBlank() || end<=start)return false
    val minutes=(LocalTime.parse(end).toSecondOfDay()-LocalTime.parse(start).toSecondOfDay())/60
    return minutes>=minHours*60 && (maxHours<=0 || minutes<=maxHours*60) &&
        pauses.none { (a,b)->a.isNotBlank() && a<end && b>start }
}

// 按真实分钟计算，避免将暂停期或服务端较大的预约步长当作连续半小时。
internal fun plusMinutes(start:String,minutes:Int):String? {
    val total=LocalTime.parse(start).toSecondOfDay()/60+minutes
    return if(total in 0..1439)LocalTime.of(total/60,total%60).toString() else null
}
internal fun Slot.lengthMinutes()=Duration.between(LocalTime.parse(start),LocalTime.parse(end)).toMinutes().toInt()
internal fun shiftedSlot(slot:Slot,start:String,valid:List<String>,length:Int=slot.lengthMinutes()):Slot {
    val preferred=plusMinutes(start,length)
    return slot.copy(start=start,end=preferred?.takeIf { it in valid } ?: valid.firstOrNull() ?: slot.end)
}

internal fun durationLabel(slot:Slot):String {
    val minutes=Duration.between(LocalTime.parse(slot.start),LocalTime.parse(slot.end)).toMinutes()
    return listOfNotNull(if(minutes>=60)"${minutes/60} 小时" else null,
        if(minutes%60!=0L)"${minutes%60} 分钟" else null).joinToString(" ")
}

// 当前预约使用上海时区的毫秒时间戳，缺失时不展示误导性的 1970 年日期。
internal fun recordSlot(start:String,end:String):Slot {
    val day=start.toLongOrNull()?.takeIf { it>0 }?.let { Instant.ofEpochMilli(it).atZone(china).toLocalDate().toString() }
    return Slot(day.orEmpty(),clock(start),clock(end))
}

internal fun Layout.availableMatch(number: String): Boolean {
    val seat = seats.singleOrNull { it.num == number } ?: return false
    return !seat.disabled && seat.label.isEmpty()
}

internal fun List<BookingRecord>.uniqueBookings(): List<BookingRecord> {
    val seen = mutableSetOf<String>()
    return filter { it.id.isBlank() || seen.add(it.id) }
}
