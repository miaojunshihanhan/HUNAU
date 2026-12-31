package com.campusbox.hunau.feature.library

internal enum class LibraryTab { Quick, Manual, Catalog }
internal enum class LibraryStage { Home, Time, Result }
internal enum class LibraryMode { Scene, Flat, List }

internal val levels=listOf("firstLevelName","secondLevelName","thirdLevelName")
internal val defaults=levels.associateWith { "" }
internal val kinds=mapOf("title" to "书名","author" to "作者","isbn" to "ISBN")
internal data class BookingSummary(val number:String,val place:String,val slot:Slot,val cancelling:Boolean=false)
internal data class Prompt(val title:String,val body:String,val booking:BookingSummary?=null,val detail:BookDetail?=null,val confirm:(()->Unit)?=null)

internal data class LibraryRoom(
    val id: String = "",
    val fields: Map<String, String> = emptyMap(),
    val advance: Int? = null
) {
    val place get() = levels.map { s(it) }.filter(String::isNotBlank).joinToString(" · ")
    fun s(key: String) = if (key == "id") id else fields[key].orEmpty()
}

internal data class BookingRecord(
    val id: String, val roomId: String, val number: String, val status: Int,
    val place: String, val startTime: String, val endTime: String
)
