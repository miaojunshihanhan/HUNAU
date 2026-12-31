package com.campusbox.hunau.shared.campuscard

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.core.network.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

internal object Dkyw {
    private val random = SecureRandom()
    private const val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

    private fun cipher(mode: Int, key: String) = Cipher.getInstance("AES/ECB/PKCS5Padding").apply {
        init(mode, SecretKeySpec(key.toByteArray(), "AES"))
    }

    fun encrypt(data: String, key: String = (1..16).map { chars[random.nextInt(chars.length)] }.joinToString("")): String {
        val prefix = (key.drop(10) + key.take(10)).reversed()
        return prefix + Base64.getEncoder().encodeToString(cipher(Cipher.ENCRYPT_MODE, key).doFinal(data.toByteArray()))
    }

    fun decrypt(value: String): String {
        val prefix = value.take(16).reversed()
        val key = prefix.drop(6) + prefix.take(6)
        return cipher(Cipher.DECRYPT_MODE, key).doFinal(Base64.getDecoder().decode(value.drop(16))).decodeToString()
    }

    fun response(raw: String): Any {
        var value = JSONTokener(raw).nextValue()
        if (value is String) value = JSONTokener(value.replace("&quot;", "\"")).nextValue()
        if (value is JSONObject && value.has("datajson")) value = JSONTokener(decrypt(value.getString("datajson"))).nextValue()
        return value
    }
}

internal class CardPayClient(private val session: CampusSession) {
     private val client = appHttpClientBuilder(session).cookieJar(session).retryOnConnectionFailure(false).followRedirects(false).build()
    val entry by lazy { loadCardHome(session) }
    val home get() = entry.first
    val openId get() = requireNotNull(home.queryParameter("openid"))
    fun url(path: String) = requireNotNull(home.resolve(path)).newBuilder().addQueryParameter("openid", openId)

    fun post(path: String, fields: JSONObject, referer: HttpUrl? = null): Any {
        val body = JSONObject().put("datajson", Dkyw.encrypt(fields.toString())).toString()
            .toRequestBody("application/json".toMediaType())
        // A one-shot body also prevents OkHttp's HTTP follow-up machinery from replaying a trade.
        val once = object : RequestBody() {
            override fun isOneShot() = true
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun writeTo(sink: okio.BufferedSink) = body.writeTo(sink)
        }
        val request = Request.Builder().url(url(path).addQueryParameter("connect_redirect", "1").build())
            .apply { referer?.let { header("Referer", it.toString()) } }
            .header("X-Requested-With", "XMLHttpRequest").post(once).build()
        return client.newCall(request).execute().use {
            if (!it.isSuccessful) throw ServiceHttpError(it.code)
            Dkyw.response(requireNotNull(it.body).string())
        }
    }

}
