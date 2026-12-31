package com.campusbox.hunau

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import com.campusbox.hunau.core.storage.CampusLocalStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class CampusMigrationTest {
    @Test fun migrateRollbackRetryAndIsolateAccounts() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val id = UUID.randomUUID().toString()
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(id + name, mode)
            override fun deleteSharedPreferences(name: String) = base.deleteSharedPreferences(id + name)
        }
        fun prefs(key: String) = context.getSharedPreferences(key,Context.MODE_PRIVATE)
        prefs("navigation").edit().putString("dock_order","课表,门禁码").commit()
        prefs("schedule").edit().putString("data","legacy").commit()
        prefs("virtual_card").edit().putString("session","opaque").commit()
        prefs("electricity_rooms").edit().putInt("A",42).commit()
        try {
            assertTrue(runCatching { CampusLocalStore(context,id) }.isFailure)
            assertTrue(prefs("navigation").contains("dock_order"))
            prefs("electricity_rooms").edit().putString("A","room").commit()
            val store = CampusLocalStore(context,id)
            assertEquals("课表,门禁码",store.setting("dock_order"))
            assertEquals("room",store.room("A"))
            assertNull(store.room("B"))
            assertEquals("opaque", store.session())
            assertFalse(prefs("navigation").contains("dock_order"))
            assertEquals("legacy",store.schedule("")?.first)
            assertNull(store.schedule("A"))
            store.saveSchedule("A","new","today")
            store.saveDevice("A","000012")
            store.updateSession { null }
            store.flush()
            val restored = CampusLocalStore(context,id)
            assertNull(restored.session())
            assertEquals("000012",restored.device("A"))
            assertNull(restored.device("B"))
            assertEquals("new" to "today",restored.schedule("A"))
            assertNull(restored.schedule("B"))
        } finally {
            base.getSharedPreferences(id + "navigation", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
}
