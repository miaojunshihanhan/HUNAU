package com.campusbox.hunau.core.network

import com.campusbox.hunau.core.session.*
import kotlinx.coroutines.*
import java.io.IOException
import java.net.ProtocolException
import javax.net.ssl.SSLException

internal class ServiceHttpError(val status: Int) : IOException("服务请求失败（HTTP $status）")

internal enum class RequestFailure { Transient, Authentication, Rejected, InvalidData, Unconfirmed }

internal fun Throwable.requestFailure(write: Boolean = false): RequestFailure = when {
    this is SessionExpired || this is LoginProblem -> RequestFailure.Authentication
    this is CampusException -> RequestFailure.Rejected
    write -> RequestFailure.Unconfirmed
    this is SSLException || this is ProtocolException -> RequestFailure.InvalidData
    this is ServiceHttpError && status !in setOf(408, 500, 502, 503, 504) -> RequestFailure.Rejected
    this is IOException -> RequestFailure.Transient
    else -> RequestFailure.InvalidData
}

// 只重试完整且可重复的读取。写请求即使超时也不能重放。
internal suspend fun <T> readRequest(block: suspend () -> T): T {
    for (wait in listOf(400L, 1200L)) {
        currentCoroutineContext().ensureActive()
        try {
            return block()
        } catch (e: IOException) {
            if (e.requestFailure() != RequestFailure.Transient) throw e
            delay(wait)
        }
    }
    currentCoroutineContext().ensureActive()
    return block()
}
