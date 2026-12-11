package com.campusbox.hunau.app

import android.content.Context
import androidx.compose.runtime.*

internal class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("virtual_card", Context.MODE_PRIVATE)
    var openId by mutableStateOf(prefs.getString("openid", null))
        private set

    var holder by mutableStateOf(com.campusbox.hunau.feature.payment.CardHolder(
        prefs.getString("name", null), prefs.getString("number", null)))
        private set
    var generation = 0L
        private set

    fun saveHolder(token: Long, value: com.campusbox.hunau.feature.payment.CardHolder) {
        if (generation != token || openId == null || holder.name != null ||
            value.name.isNullOrBlank() || value.studentNumber.isNullOrBlank()) return
        prefs.edit().putString("name", value.name).putString("number", value.studentNumber).apply()
        holder = value
    }

    fun bind(id: String?) {
        generation++
        holder = com.campusbox.hunau.feature.payment.CardHolder(null, null)
        prefs.edit().remove("name").remove("number").putString("openid", id).apply()
        openId = id
    }
}
