package com.campusbox.hunau

import androidx.test.platform.app.InstrumentationRegistry
import com.campusbox.hunau.core.session.CampusSession
import com.campusbox.hunau.core.session.SessionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SessionStoreTest {
    @Test fun onlyCurrentSessionAndGenerationMayCommit() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = SessionStore.get(context)
        assertSame(store, SessionStore.get(context.applicationContext))

        // 只构造旧快照，不更改设备上的登录信息。
        val current = store.snapshot()
        val other = CampusSession("fixture")
        var count = 0
        store.ifCurrent(current.copy(generation = current.generation - 1)) { count++ }
        store.ifCurrent(current.copy(session = other)) { count++ }
        assertEquals(0, count)
        store.ifCurrent(current) { count++ }
        assertEquals(1, count)
    }
}
