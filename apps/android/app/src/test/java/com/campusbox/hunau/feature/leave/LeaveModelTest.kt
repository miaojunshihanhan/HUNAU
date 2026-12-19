package com.campusbox.hunau.feature.leave

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.mockito.Mockito.*
import java.net.SocketTimeoutException

@OptIn(ExperimentalCoroutinesApi::class)
class LeaveModelTest {
    private val api = mock(LeaveApi::class.java)
    private val row = LeaveRecord(mapOf("ID" to "one","SHZT" to "0"))

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        `when`(api.list()).thenReturn(listOf(row))
    }

    @After fun resetDispatcher() = Dispatchers.resetMain()

    private suspend fun LeaveModel.idle() {
        withTimeout(5000) { while (busy) delay(10) }
    }

    @Test fun firstFailureThenEmptyListAndRefresh() = runBlocking {
        `when`(api.list()).thenThrow(IllegalStateException()).thenReturn(emptyList()).thenReturn(listOf(row))
        val model = LeaveModel(api)
        model.idle()
        assertFalse(model.hasLoadedList)
        requireNotNull(model.retry).invoke()
        model.idle()
        assertTrue(model.hasLoadedList)
        assertTrue(model.rows.isEmpty())
        model.refresh()
        assertTrue(model.hasLoadedList)
        model.idle()
        assertEquals(listOf(row), model.rows)
    }

    @Test fun submitAndRefresh() = runBlocking {
        val model = LeaveModel(api)
        model.idle()
        val type = Choice("1","事假")
        val city = Choice("c","城市")
        val form = Draft(listOf(type),listOf(city),FormSpec())
        form.type = type
        form.contact = "联系人"
        form.phone = "13800000000"
        form.reason = "回家"
        form.start = "2026-10-01 08:00"
        form.end = "2026-10-01 10:00"
        form.length = 0 to 2
        model.draft = form
        model.confirm()
        model.confirm()
        model.idle()
        verify(api).submit(form.fields(),null)
        verify(api,times(2)).list()
        assertFalse(model.child)
    }

    @Test fun timeoutDoesNotReplayCancellation() = runBlocking {
        doAnswer { throw SocketTimeoutException() }.`when`(api).cancel(row)
        val model = LeaveModel(api)
        model.idle()
        model.detail = row
        model.confirm()
        model.idle()
        verify(api).cancel(row)
        assertTrue(model.notice.contains("核对"))
        assertFalse(model.child)
    }

    @Test fun refusalKeepsDetail() = runBlocking {
        doAnswer { throw Rejected("审核中") }.`when`(api).cancel(row)
        val model = LeaveModel(api)
        model.idle()
        model.detail = row
        model.confirm()
        model.idle()
        assertEquals("审核中",model.error)
        assertTrue(model.child)
    }
}
