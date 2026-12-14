package com.campusbox.hunau.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.*
import com.campusbox.hunau.feature.payment.CardHolder
import okhttp3.Cookie
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.Base64
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec

internal class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("virtual_card", Context.MODE_PRIVATE)
    private fun key(): SecretKey {
        val alias = "campus-session-v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
            generateKey()
        }
    }
    private fun readSavedSession(): JSONObject? {
        val data = prefs.getString("session",null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val bytes = Base64.getDecoder().decode(data)
            cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))
            JSONObject(String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8))
        }.getOrNull()
    }

    fun savedOpenId(session: CampusSession): String {
        val saved = readSavedSession()
        if (saved == null || saved.optString("account") != session.account)
            throw CampusException("当前账号的本地会话不可用")
        return saved.optString("openid").takeIf { it.isNotBlank() }
            ?: throw CampusException("请先打开门禁码页面并等待加载完成")
    }

    private fun restore(): CampusSession? {
        val json = readSavedSession() ?: return null
        return runCatching {
            val items = json.getJSONArray("cookies")
            val cookies = (0 until items.length()).map { i ->
                val c = items.getJSONObject(i)
                Cookie.Builder().name(c.getString("n")).value(c.getString("v")).path(c.getString("p")).apply {
                    if (c.getBoolean("h")) hostOnlyDomain(c.getString("d")) else domain(c.getString("d"))
                    if (c.getBoolean("s")) secure()
                    if (c.getBoolean("http")) httpOnly()
                    expiresAt(c.getLong("exp"))
                }.build()
            }
            CampusSession(json.getString("account"),cookies).apply {
                val openId = json.optString("openid")
                if (openId.isNotBlank()) {
                    home = HttpUrl.Builder().scheme("https").host(CARD)
                        .addPathSegments("home/openHomePage")
                        .addQueryParameter("openid", openId).build()
                }
            }
        }.getOrNull()
    }
    var current by mutableStateOf(restore())
        private set
    var holder by mutableStateOf(CardHolder(null,null))
        private set
    var generation = 0L
        private set
    init { prefs.edit().remove("openid").remove("name").remove("number").apply() }
    private fun persist(session: CampusSession) {
        val cookies = JSONArray()
        session.snapshot().forEach { c -> cookies.put(JSONObject().put("n",c.name).put("v",c.value)
            .put("d",c.domain).put("p",c.path).put("h",c.hostOnly).put("s",c.secure).put("http",c.httpOnly).put("exp",c.expiresAt)) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val plain = JSONObject().put("account",session.account).put("cookies",cookies)
            .put("openid", session.home?.queryParameter("openid")).toString()
        prefs.edit().putString("session",Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()))).apply()
    }
    fun saveSession(session: CampusSession) {
        if (current === session) persist(session)
    }
    fun saveHolder(token: Long,value: CardHolder) {
        if (generation != token) return
        current?.let(::persist)
        holder = value
    }
    fun bind(value: CampusSession?) {
        if (value == null) prefs.edit().remove("session").apply() else persist(value)
        generation++
        holder = CardHolder(null,null)
        current = value
    }
}
