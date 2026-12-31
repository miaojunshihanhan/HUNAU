package com.campusbox.hunau.feature.timetable

import com.campusbox.hunau.core.session.*
import com.campusbox.hunau.shared.academic.AcademicGateway

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class TimetableViewModel(private val repository: TimetableRepository, private val gateway: AcademicGateway, private val expired: () -> Unit) : ViewModel() {
    var state by mutableStateOf(TimetableState())
        private set
    private val updates = Mutex()

    init {
        viewModelScope.launch { updates.withLock { state = withContext(Dispatchers.IO) { repository.read() } } }
    }

    var completed by mutableStateOf<Int?>(null)
        private set

    fun adjust(snapshot: TimetableState, changes: List<Change>) {
        viewModelScope.launch {
            updates.withLock {
                if (state !== snapshot) return@withLock
                try {
                    state = withContext(Dispatchers.IO) { repository.adjust(snapshot,changes) }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { state = state.copy(message="调整保存失败，请重试") }
            }
        }
    }

    fun clearMessage() { state = state.copy(message="") }

    fun importAcademic() {
        if (completed != null) return
        completed = 0
        viewModelScope.launch {
            try {
                updates.withLock {
                    state = state.copy(message = "")
                    val token = withContext(Dispatchers.IO) { gateway.token() }
                    val term = academicTerm({ week -> gateway.week(token, week) }) { completed = it }
                    state = withContext(Dispatchers.IO) { repository.saveAcademic(term) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpired) {
                expired()
            } catch (e: CampusException) {
                state = state.copy(message = e.reason)
            } catch (e: java.io.IOException) {
                state = state.copy(message = "连接教务系统失败，请检查网络后重试")
            } catch (e: Exception) {
                state = state.copy(message = "教务课表读取或保存失败，请重试")
            } finally {
                completed = null
            }
        }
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
