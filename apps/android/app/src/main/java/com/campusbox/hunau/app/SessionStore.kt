package com.campusbox.hunau.app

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
import java.util.concurrent.FutureTask
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec

internal class SessionStore(val local: CampusLocalStore) {
    private data class Credentials(val username: String, val password: String)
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
        val data = local.session() ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val bytes = Base64.getDecoder().decode(data)
            cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))
            JSONObject(String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8))
        }.getOrNull()
    }

    private var credentials: Credentials? = null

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
            json.optString("username").takeIf { it.isNotBlank() }?.let { username ->
                json.optString("password").takeIf { it.isNotEmpty() }?.let { password ->
                    credentials = Credentials(username, password)
                }
            }
            CampusSession(json.getString("account"),cookies).apply {
                val openId = json.optString("openid")
                if (openId.isNotBlank()) {
                    home = HttpUrl.Builder().scheme("https").host(CARD)
                        .addPathSegments("home/openHomePage")
                        .addQueryParameter("openid", openId).build()
                }
            }.also(::attach)
        }.getOrNull()
    }
    var current by mutableStateOf(restore())
        private set
    var holder by mutableStateOf(CardHolder(null,null))
        private set
    var generation = 0L
        private set
    private val relogin = AtomicReference<FutureTask<CampusSession>?>(null)

    private fun attach(session: CampusSession) {
        session.attachReauthentication { reauthenticate() }
    }
    private fun persist(session: CampusSession) = local.updateSession {
        val cookies = JSONArray()
        session.snapshot().forEach { c -> cookies.put(JSONObject().put("n",c.name).put("v",c.value)
            .put("d",c.domain).put("p",c.path).put("h",c.hostOnly).put("s",c.secure).put("http",c.httpOnly).put("exp",c.expiresAt)) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val saved = credentials
        val plain = JSONObject().put("account",session.account).put("cookies",cookies)
            .put("username", saved?.username).put("password", saved?.password)
            .put("openid", session.home?.queryParameter("openid")).toString()
        Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()))
    }
    fun saveSession(session: CampusSession) {
        if (current === session) persist(session)
    }
    fun saveHolder(token: Long,value: CardHolder) {
        if (generation != token) return
        current?.let(::persist)
        holder = value
    }
    fun bind(value: CampusSession?, password: String? = null) {
        if (value == null) {
            credentials = null
            local.updateSession { null }
        } else {
            if (password != null) credentials = Credentials(value.account, password)
            attach(value)
            persist(value)
        }
        generation++
        holder = CardHolder(null,null)
        current = value
    }

    /** Re-authenticates the global SSO session once and updates the existing session in place. */
    fun reauthenticate(): CampusSession {
        val active = current ?: throw SessionExpired()
        val saved = credentials ?: throw SessionExpired()
        val task = FutureTask<CampusSession> {
            val attempt = CampusSession(saved.username)
            attempt.login(saved.password)
            if (current !== active) current ?: throw SessionExpired()
            active.replaceFrom(attempt)
            generation++
            holder = CardHolder(null, null)
            persist(active)
            active
        }
        val running = relogin.updateAndGet { it ?: task }!!
        if (running === task) task.run()
        return try {
            running.get()
        } catch (e: ExecutionException) {
            val cause = e.cause
            if (cause is CampusException) throw cause
            throw CampusException("统一认证续登失败，请重新登录", cause = cause)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CampusException("统一认证续登被中断，请重试", cause = e)
        } finally {
            relogin.compareAndSet(running, null)
        }
    }
}
