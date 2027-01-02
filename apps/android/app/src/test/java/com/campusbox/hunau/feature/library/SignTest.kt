package com.campusbox.hunau.feature.library

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*
import java.net.SocketTimeoutException

@OptIn(ExperimentalCoroutinesApi::class)
class SignTest {
    @Test fun singleWriteAndReadOnlyVerification() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            for (failure in listOf(null, IllegalStateException("未到签到时间"), SocketTimeoutException())) {
                val api = mock(LibraryApi::class.java)
                val repository = mock(LibraryRepository::class.java)
                doReturn(api).`when`(repository).api
                // 在读取入口结束模拟响应，验证只回读，不依赖真实账号或房间布局。
                doThrow(IllegalStateException("模拟读取")).`when`(api).index()
                val model = LibraryModel(repository, dispatcher)
                advanceUntilIdle()
                clearInvocations(api)
                model.problem = ""
                val row = BookingRecord("1","1","01",0,"示例","0","1")
                model.current = listOf(row)
                if (failure != null) doAnswer { throw failure }.`when`(api).action("sign", row)
                model.history = listOf(row)
                model.action(row,"sign","签到")
                assertFalse(model.writing)
                model.history = null
                repeat(2) { model.action(row,"sign","签到") }
                assertTrue(model.writing)
                assertNull(model.prompt)
                advanceUntilIdle()
                verify(api).action("sign", row)
                verify(api, times(if (failure is IllegalStateException) 0 else 1)).index()
                assertEquals(when (failure) {
                    null -> "签到成功"
                    is IllegalStateException -> "未到签到时间"
                    else -> "结果待确认，请刷新核实"
                }, model.notice)
                assertFalse(model.writing)
            }
        } finally { Dispatchers.resetMain() }
    }
}
