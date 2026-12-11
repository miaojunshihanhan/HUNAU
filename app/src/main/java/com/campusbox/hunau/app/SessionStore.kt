package com.campusbox.hunau.app

import android.content.Context
import androidx.compose.runtime.*

internal class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("virtual_card", Context.MODE_PRIVATE)
    var openId by mutableStateOf(prefs.getString("openid", null))
        private set

    fun bind(id: String?) {
        prefs.edit().putString("openid", id).apply()
        openId = id
    }
}
