package com.campusbox.hunau.feature.bus

import kotlinx.coroutines.channels.Channel
import androidx.compose.runtime.*
import androidx.lifecycle.*
import com.campusbox.hunau.core.network.appHttpClientBuilder
import kotlinx.coroutines.*
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

private val busClient=appHttpClientBuilder().callTimeout(8,TimeUnit.SECONDS).build()
internal suspend fun fetchBus(url:String,post:Boolean=false):ByteArray = suspendCancellableCoroutine { continuation ->
    val request=Request.Builder().url(url).apply {
        if(post) post(ByteArray(0).toRequestBody())
    }.build()
    val call=busClient.newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object:okhttp3.Callback {
        override fun onFailure(call:okhttp3.Call,e:java.io.IOException){
            continuation.resumeWith(Result.failure(e))
        }
        override fun onResponse(call:okhttp3.Call,response:okhttp3.Response) {
            continuation.resumeWith(runCatching {
                response.use { check(it.isSuccessful); requireNotNull(it.body).bytes() }
            })
        }
    })
}


internal data class BusFeed(
    val fleet: List<Shuttle>?, val failed: Boolean, val refreshing: Boolean, val refresh: () -> Unit
)

@Composable
internal fun rememberBusFeed(lifecycle: Lifecycle): BusFeed {
    var fleet by remember { mutableStateOf<List<Shuttle>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val refresh=remember { Channel<Unit>(Channel.CONFLATED) }
    var refreshing by remember { mutableStateOf(false) }
    val requestRefresh: () -> Unit = {
        if(!refreshing){
            refreshing=true
            refresh.trySend(Unit)
        }
    }
    // 独立于网络轮询清理旧车，避免请求超时或等待重试延长显示时间。
    val expiry=fleet?.minOfOrNull { it.expiresAt }
    LaunchedEffect(expiry,lifecycle) {
        if(expiry!=null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay((expiry-System.currentTimeMillis()).coerceAtLeast(0L))
            val now=System.currentTimeMillis()
            fleet=fleet?.filterNot { it.expired(now) }
        }
    }
    LaunchedEffect(lifecycle,refresh){
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
            try {
                while(isActive){
                    // 仅手动刷新展示反馈，快速响应时保留一段可见时间。
                    refresh.tryReceive()
                    val started=android.os.SystemClock.elapsedRealtime()
                    try {
                        val previous=fleet.orEmpty()
                        fleet=withContext(Dispatchers.IO){
                            val bytes=fetchBus("https://bus.jingzhixx.com/index.php/api/device/busGps",true)
                            decodeBuses(bytes.decodeToString(),previous,System.currentTimeMillis())
                        }
                        failed=false
                    } catch(e:CancellationException){throw e} catch(_:Exception){
                        failed=true
                        val now=System.currentTimeMillis()
                        fleet=fleet?.filterNot { it.expired(now) }?.map { it.hold(now) }
                    }
                    // 手动刷新与正在进行的轮询共用一次请求。
                    if(refreshing) {
                        refresh.tryReceive()
                        delay((550L-(android.os.SystemClock.elapsedRealtime()-started)).coerceAtLeast(0))
                        refreshing=false
                    }
                    withTimeoutOrNull(if(failed) 15000L else 3000L) { refresh.receive() }
                }
            } finally {
                val now=System.currentTimeMillis()
                fleet=fleet?.filterNot { it.expired(now) }?.map { it.suspendTracking(now) }
            }
        }
    }
    return BusFeed(fleet, failed, refreshing, requestRefresh)
}
