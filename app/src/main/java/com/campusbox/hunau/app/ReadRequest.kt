package com.campusbox.hunau.app

import kotlinx.coroutines.*
import java.io.IOException
import java.net.ProtocolException
import javax.net.ssl.SSLException

internal class ServiceHttpError(val status: Int) : IOException("服务请求失败（HTTP $status）")

// Only wrap a complete, repeatable read. Never wrap a payment or device command.
internal suspend fun <T> readRequest(block: suspend () -> T): T {
    for (wait in listOf(400L, 1200L)) {
        currentCoroutineContext().ensureActive()
        try {
            return block()
        } catch (e: IOException) {
            if (e is SSLException || e is ProtocolException ||
                e is ServiceHttpError && e.status !in setOf(408, 500, 502, 503, 504)) throw e
            delay(wait)
        }
    }
    currentCoroutineContext().ensureActive()
    return block()
}
