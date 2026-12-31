package com.campusbox.hunau.core.session

import com.campusbox.hunau.core.storage.*
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.*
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

internal data class CardHolder(val name: String?, val studentNumber: String?)

internal class SessionStore private constructor(val local: CampusLocalStore) {
    companion object {
        // 前台和广播共享同一个续登任务，避免各自从磁盘恢复过期会话。
        @Volatile private var instance: SessionStore? = null
        fun get(context: android.content.Context): SessionStore = instance ?: synchronized(this) {
            instance ?: SessionStore(CampusLocalStore.get(context)).also { instance = it }
        }
    }

    data class Snapshot(val session: CampusSession?, val generation: Long)
    @Synchronized fun snapshot() = Snapshot(current, generation)

    @Synchronized fun ifCurrent(snapshot: Snapshot, action: () -> Unit) {
        if (snapshot.session === current && snapshot.generation == generation) action()
    }

    @Synchronized fun signOutIfCurrent(session: CampusSession) {
        if (current === session) bind(null)
    }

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
    @Volatile var generation = 0L
        private set
    private val relogin = AtomicReference<FutureTask<CampusSession>?>(null)

    private fun attach(session: CampusSession) {
        session.attachReauthentication { reauthenticate(session) }
    }
    private fun persist(session: CampusSession) {
        // 异步写入期间可能切换账号，凭据必须与排队时的会话对应。
        val saved = credentials
        local.updateSession { encodeSession(session, saved) }
    }

    private fun encodeSession(session: CampusSession, saved: Credentials?): String {
        val cookies = JSONArray()
        session.snapshot().forEach { c -> cookies.put(JSONObject().put("n",c.name).put("v",c.value)
            .put("d",c.domain).put("p",c.path).put("h",c.hostOnly).put("s",c.secure).put("http",c.httpOnly).put("exp",c.expiresAt)) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val plain = JSONObject().put("account",session.account).put("cookies",cookies)
            .put("username", saved?.username).put("password", saved?.password)
            .put("openid", session.home?.queryParameter("openid")).toString()
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()))
    }
    @Synchronized fun saveSession(session: CampusSession) {
        if (current === session) persist(session)
    }
    @Synchronized fun saveHolder(token: Long,value: CardHolder) {
        if (generation != token) return
        current?.let(::persist)
        holder = value
    }
    @Synchronized fun bind(value: CampusSession?, password: String? = null) {
        relogin.set(null)
        if (value == null) {
            credentials = null
            local.updateSession { null }
        } else {
            if (password != null) credentials = Credentials(value.account, password)
            if (credentials?.username != value.account) credentials = null
            attach(value)
            persist(value)
        }
        generation++
        holder = CardHolder(null,null)
        current = value
    }

    /** Re-authenticates the global SSO session once and updates the existing session in place. */
    fun reauthenticate(active: CampusSession): CampusSession {
        val running = synchronized(this) {
            if (current !== active) throw SessionExpired()
            val saved = credentials?.takeIf { it.username == active.account } ?: throw SessionExpired()
            relogin.get() ?: FutureTask<CampusSession> {
                val attempt = CampusSession(saved.username)
                attempt.login(saved.password)
                synchronized(this) {
                    // 登录期间可能已切换账号，旧请求不能覆盖新会话。
                    if (current !== active) throw SessionExpired()
                    active.replaceFrom(attempt)
                    generation++
                    holder = CardHolder(null, null)
                    persist(active)
                    active
                }
            }.also { relogin.set(it) }
        }
        running.run()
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
            if (running.isDone) relogin.compareAndSet(running, null)
        }
    }
}
