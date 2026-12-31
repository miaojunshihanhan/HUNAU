package com.campusbox.hunau.feature.bus

import android.Manifest.permission.*
import android.annotation.SuppressLint
import android.location.LocationManager
import android.location.LocationListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.*
import kotlinx.coroutines.*

@SuppressLint("MissingPermission")
@Composable
internal fun rememberBusLocation(lifecycle: Lifecycle): BusPoint? {
    val context=LocalContext.current
    var userPoint by remember { mutableStateOf<BusPoint?>(null) }
    var permitted by remember { mutableStateOf(context.checkSelfPermission(ACCESS_COARSE_LOCATION)==0) }
    val ask=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        permitted=it.values.any { value -> value }
    }
    LaunchedEffect(Unit){ if(!permitted) ask.launch(arrayOf(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION)) }
    LaunchedEffect(permitted,lifecycle){
        if(permitted) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
            val manager=context.getSystemService(LocationManager::class.java) ?: return@repeatOnLifecycle
            val listener=object:LocationListener {
                override fun onLocationChanged(fix:android.location.Location) {
                    if(!isActive) return
                    val p=devicePoint(fix.latitude,fix.longitude)
                    userPoint=p.takeIf { it.distance(loop[9])<3000 }
                }
                override fun onProviderDisabled(provider:String) { userPoint=null }
            }
            try {
                val provider=listOf("fused","network","gps").firstOrNull { manager.isProviderEnabled(it) }
                    ?: return@repeatOnLifecycle
                manager.requestLocationUpdates(provider,5000L,4f,context.mainExecutor,listener)
                awaitCancellation()
            } catch(_:SecurityException){ permitted=false } finally {
                manager.removeUpdates(listener)
                userPoint=null
            }
        }
    }
    return userPoint
}
