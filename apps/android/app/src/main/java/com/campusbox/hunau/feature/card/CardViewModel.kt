package com.campusbox.hunau.feature.card

import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*

internal data class CardState(val card: VirtualCard? = null, val failed: Boolean = false)

internal class CardViewModel(
    private val load: suspend () -> VirtualCard,
    private val now: () -> Long = SystemClock::elapsedRealtime
) : ViewModel() {
    private var cached by mutableStateOf(CardState())
    val state: CardState
        get() = if (cached.card != null && now() >= expiresAt) CardState() else cached
    private var expiresAt = 0L
    private var active = false
    private var task: Job? = null

    fun enter() {
        if (active) return
        active = true
        if (state.card == null) refresh() else scheduleExpiry()
    }

    fun leave() {
        active = false
        task?.cancel()
    }

    fun clearSession() {
        leave()
        cached = CardState()
        expiresAt = 0L
    }

    fun refresh() {
        if (!active) return
        task?.cancel()
        cached = CardState()
        task = viewModelScope.launch {
            try {
                val card = com.campusbox.hunau.core.network.readRequest { load() }
                ensureActive()
                expiresAt = now() + 60_000L
                cached = CardState(card)
                scheduleExpiry()
            } catch (e: CancellationException) {
                throw e
            } catch (_: com.campusbox.hunau.core.session.SessionExpired) {
                return@launch
            } catch (_: Exception) {
                ensureActive()
                cached = CardState(failed = true)
            }
        }
    }

    private fun scheduleExpiry() {
        task = viewModelScope.launch {
            delay((expiresAt - now()).coerceAtLeast(0))
            refresh()
        }
    }
}
