package com.campusbox.hunau

import androidx.test.platform.app.InstrumentationRegistry
import com.campusbox.hunau.feature.timetable.TimetableRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TimetableImportTest {
    @Test fun failedImportsPreserveLastGoodSchedule() = runBlocking {
        val repository = TimetableRepository(InstrumentationRegistry.getInstrumentation().context)
        val source = listOf("{}", "[]", """{"tableName":"春季","maxWeek":18,"startDate":"2026-3-2"}""",
            """[{"id":1,"courseName":"数学"}]""",
            """[{"id":1,"day":1,"startNode":1,"step":2,"startWeek":1,"endWeek":18}]""").joinToString("\n")
        val saved = repository.importStream(source.byteInputStream())
        assertEquals("数学", saved.term!!.lessons.single().name)
        assertEquals(saved, repository.read())
        for (invalid in listOf("invalid".toByteArray(), ByteArray(2_000_001))) {
            assertTrue(runCatching { repository.importStream(invalid.inputStream()) }.isFailure)
            assertEquals(saved, repository.read())
        }
    }
}
