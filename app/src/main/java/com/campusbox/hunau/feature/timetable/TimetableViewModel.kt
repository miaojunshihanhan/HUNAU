package com.campusbox.hunau.feature.timetable

import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class TimetableViewModel(private val repository: TimetableRepository) : ViewModel() {
    var state by mutableStateOf(TimetableState())
        private set
    private val updates = Mutex()

    init {
        viewModelScope.launch { updates.withLock { state = repository.read() } }
    }

    fun importSchedule(uri: Uri) {
        viewModelScope.launch {
            updates.withLock {
                try {
                    state = repository.importSchedule(uri)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    state = state.copy(message = "无法读取此文件，请选择 WakeUp 导出的 .wakeup_schedule 文件。")
                }
            }
        }
    }
}
