package com.campusbox.hunau.feature.notice

import com.campusbox.hunau.core.network.readRequest

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.campusbox.hunau.core.session.CampusException
import com.campusbox.hunau.core.session.SessionExpired
import kotlinx.coroutines.*
import java.time.Year
import java.time.ZoneId

internal class NoticeModel(
    private val api: Notices,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val expired: () -> Unit
) : ViewModel() {
    val currentYear = Year.now(ZoneId.of("Asia/Shanghai")).value
    var year by mutableIntStateOf(currentYear)
        private set
    var filter by mutableIntStateOf(0)
    var rows by mutableStateOf(emptyList<Notice>())
        private set
    var busy by mutableStateOf(false)
        private set
    val refreshing get() = busy && !retryMore
    var error by mutableStateOf<String?>(null)
        private set
    var selected by mutableStateOf<Notice?>(null)
        private set
    var loadingDetail by mutableStateOf(false)
        private set
    var detailError by mutableStateOf<String?>(null)
        private set
    var readError by mutableStateOf(false)
        private set
    private var cursor by mutableStateOf("")
    val hasMore get() = cursor.isNotEmpty()
    private val seen = mutableSetOf<String>()
    private val syncing = mutableStateListOf<String>()
    val marking get() = selected?.uuid in syncing
    private var listJob: Job? = null
    private var detailJob: Job? = null
    private var retryMore = false

    init { load() }

    fun changeYear(value: Int) {
        if (year == value) return
        listJob?.cancel()
        busy = false
        year = value
        rows = emptyList()
        cursor = ""
        load()
    }

    fun retry() = load(retryMore)

    fun load(more: Boolean = false) {
        if (busy || more && !hasMore) return
        val start = if (more) cursor else ""
        val target = year
        retryMore = more
        busy = true
        error = null
        listJob = viewModelScope.launch {
            try {
                val page = withContext(io) { readRequest { api.list(target, start) } }
                if (!more) seen.clear()
                seen.add(start)
                cursor = page.next.takeUnless { it in seen }.orEmpty()
                rows = ((if (more) rows else emptyList()) + page.rows).distinctBy { it.uuid }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpired) {
                expired()
            } catch (e: Exception) {
                error = (e as? CampusException)?.reason ?: "通知加载失败，请检查网络后重试"
            } finally {
                if (isActive) busy = false
            }
        }
    }

    fun close() {
        detailJob?.cancel()
        selected = null
    }

    fun open(row: Notice) {
        close()
        selected = row
        detailError = null
        readError = false
        loadingDetail = true
        detailJob = viewModelScope.launch {
            try {
                val detail = withContext(io) { readRequest { api.detail(row) } }
                selected = detail.copy(title = if (row.survey && !detail.survey) row.title else detail.title,
                    sender = if (row.survey && detail.sender.isBlank()) row.sender else detail.sender, read = rows.firstOrNull { it.uuid == row.uuid }?.read ?: detail.read)
                mark()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpired) {
                expired()
            } catch (e: Exception) {
                detailError = "通知详情加载失败，请重试"
            } finally {
                if (isActive) loadingDetail = false
            }
        }
    }

    fun mark() {
        val row = selected ?: return
        if (row.read || row.uuid in syncing) return
        syncing.add(row.uuid)
        readError = false
        viewModelScope.launch {
            try {
                withContext(io) { api.mark(row.id) }
                rows = rows.map { if (it.uuid == row.uuid) it.copy(read = true) else it }
                selected?.takeIf { it.uuid == row.uuid }?.let { selected = it.copy(read = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionExpired) {
                expired()
            } catch (e: Exception) {
                if (selected?.uuid == row.uuid) readError = true
            } finally {
                syncing.remove(row.uuid)
            }
        }
    }
}
