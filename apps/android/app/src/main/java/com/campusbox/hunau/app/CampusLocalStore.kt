package com.campusbox.hunau.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap

internal class CampusDatabase(context: Context, name: String) : SQLiteOpenHelper(context, name, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        for (table in listOf("app_settings", "account_settings", "electricity_rooms", "sessions")) {
            db.execSQL("CREATE TABLE $table (id TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
        }
        db.execSQL("CREATE TABLE timetables (id TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL, imported TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("缺少数据库升级路径 $oldVersion → $newVersion")
    }
}

internal class CampusLocalStore internal constructor(context: Context, name: String = "campus.db") {
    val sessions by lazy { SessionStore.restoreFrom(this) }
    private val helper = CampusDatabase(context, name)
    private val db = helper.writableDatabase
    private val values = ConcurrentHashMap<Pair<String, String>, String>()
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val failures = kotlinx.coroutines.flow.MutableStateFlow(false)
    val writeFailure: kotlinx.coroutines.flow.StateFlow<Boolean> = failures

    init {
        migrate(context)
        for (table in listOf("app_settings", "account_settings", "electricity_rooms", "sessions")) {
            db.rawQuery("SELECT id,value FROM $table", null).use {
                while (it.moveToNext()) values[table to it.getString(0)] = it.getString(1)
            }
        }
    }

    private fun migrate(context: Context) {
        val files = mutableListOf("navigation", "updates", "electricity_rooms", "virtual_card", "schedule")
        File(context.applicationInfo.dataDir, "shared_prefs").listFiles()?.filter {
            it.name.startsWith("schedule_") && it.extension == "xml"
        }?.forEach { files.add(it.nameWithoutExtension) }
        if (db.version == 1 && db.rawQuery("SELECT 1 FROM app_settings WHERE id='migrated'", null)
                .use { it.moveToFirst() }) return
        db.beginTransaction()
        try {
            fun copy(table: String, id: String, value: String?, stamp: String = "") {
                if (value == null) return
                if (table == "timetables") saveSchedule(id, value, stamp)
                else db.execSQL("INSERT INTO $table VALUES (?,?)", arrayOf(id, value))
                db.rawQuery("SELECT value=? FROM $table WHERE id=?", arrayOf(value,id)).use {
                    check(it.moveToFirst() && it.getInt(0) == 1)
                }
            }
            for (file in files) {
                val old = context.getSharedPreferences(file, Context.MODE_PRIVATE)
                when (file) {
                    "navigation" -> {
                        val order = old.getString("dock_order", null) ?: old.getStringSet("dock", null)?.let { set ->
                            listOf("门禁码","课表","用水服务").filter { it in set }.joinToString(",")
                        }
                        copy("app_settings", "dock_order", order)
                    }
                    "updates" -> {
                        copy("app_settings", "automatic", old.getBoolean("automatic",true).toString())
                        copy("app_settings", "lastAttempt", old.getLong("lastAttempt",0).toString())
                    }
                    "virtual_card" -> copy("sessions", "active", old.getString("session",null))
                    "electricity_rooms" -> old.all.forEach { (id, room) ->
                        copy("electricity_rooms", id, room as String)
                    }
                    else -> {
                        val id = if (file == "schedule") "" else Uri.decode(file.removePrefix("schedule_"))
                        copy("timetables", id, old.getString("data", null), old.getString("imported", "").orEmpty())
                    }
                }
            }
            copy("app_settings", "migrated", "1")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        files.forEach { context.deleteSharedPreferences(it) }
    }

    private fun put(table: String, id: String, value: String?) {
        if (value == null) values.remove(table to id) else values[table to id] = value
        if (value == null) db.delete(table,"id=?",arrayOf(id))
        else db.execSQL("INSERT OR REPLACE INTO $table VALUES (?,?)", arrayOf(id,value))
    }

    private fun enqueue(table: String, id: String, value: String) {
        values[table to id] = value
        writer.launch {
            try { db.execSQL("INSERT OR REPLACE INTO $table VALUES (?,?)", arrayOf(id,value)) }
            catch (_: android.database.SQLException) { failures.value = true }
        }
    }

    fun setting(id: String) = values["app_settings" to id]
    fun setSetting(id: String, value: String) = enqueue("app_settings", id, value)
    fun room(account: String) = values["electricity_rooms" to account]
    fun saveRoom(account: String, value: String) = enqueue("electricity_rooms",account,value)
    fun device(account: String) = values["account_settings" to account]
    fun saveDevice(account: String, code: String) = enqueue("account_settings",account,code)
    fun session() = values["sessions" to "active"]
    fun updateSession(encrypt: () -> String?) {
        writer.launch {
            try { put("sessions","active", encrypt()) }
            catch (_: Exception) { failures.value = true }
        }
    }

    internal suspend fun flush() { writer.launch {}.join() }

    fun schedule(account: String) = db.rawQuery("SELECT value,imported FROM timetables WHERE id=?", arrayOf(account)).use {
        if (it.moveToFirst()) it.getString(0) to it.getString(1) else null
    }

    fun saveSchedule(account: String, value: String, imported: String) {
        db.execSQL("INSERT OR REPLACE INTO timetables VALUES (?,?,?)",arrayOf(account,value,imported))
    }

    companion object {
        @Volatile private var instance: CampusLocalStore? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: CampusLocalStore(context.applicationContext).also { instance = it }
        }
    }
}
