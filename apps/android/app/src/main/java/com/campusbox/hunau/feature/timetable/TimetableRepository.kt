package com.campusbox.hunau.feature.timetable

import android.content.Context
import android.net.Uri
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class TimetableState(val term: Term? = null, val imported: String = "", val message: String = "",
    val original: Term? = term, val changes: List<Change> = emptyList())

internal class TimetableRepository(context: Context, account: String? = null) {
    private val app = context.applicationContext
    private val local by lazy { com.campusbox.hunau.core.storage.CampusLocalStore.get(context) }
    private val owner = account.orEmpty()
    private val resolver = context.contentResolver

    private fun key(term: Term) = "changes/${term.start}/${term.name}"

    private fun snapshot(term: Term?, imported: String): TimetableState {
        if (term == null) return TimetableState(imported=imported)
        val raw = app.prefs(owner).getString(key(term), null)
        val changes = try { raw?.let(Change::decode).orEmpty() } catch (_: Exception) {
            return TimetableState(term, imported, "调整记录读取失败", original=null)
        }
        return TimetableState(term.adjust(changes).term, imported, original=term, changes=changes)
    }

    fun adjust(state: TimetableState, rules: List<Change>): TimetableState {
        val original = requireNotNull(state.original)
        val json = org.json.JSONArray(rules.map { it.encode() })
        check(app.prefs(owner).edit().putString(key(original),json.toString()).commit())
        CourseReminderScheduler.refresh(app)
        return state.copy(term=original.adjust(rules).term, changes=rules, message="")
    }

    suspend fun read() = withContext(Dispatchers.IO) {
        val stored = local.schedule(owner)
        val term = stored?.first?.let { runCatching { parseTerm(it) }.getOrNull() }
        snapshot(term, stored?.second.orEmpty())
    }

    suspend fun importSchedule(uri: Uri) = withContext(Dispatchers.IO) {
        importStream(checkNotNull(resolver.openInputStream(uri)))
    }

    internal fun importStream(input: InputStream): TimetableState {
        val raw = input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var count = stream.read(buffer)
            while (count != -1) {
                require(output.size() + count <= 2_000_000)
                output.write(buffer, 0, count)
                count = stream.read(buffer)
            }
            output.toString("UTF-8")
        }
        val term = parseTerm(raw)
        return save(raw, term)
    }

    fun saveAcademic(term: Term) = save(term.toScheduleText(), term)

    private fun save(raw: String, term: Term): TimetableState {
        val imported = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        // 解析成功后才清除旧调整，取消选择或导入失败时仍可使用原课表。
        val previous = local.schedule(owner)?.first?.let { runCatching { parseTerm(it) }.getOrNull() }
        val prefs = app.prefs(owner)
        val keys = setOfNotNull(previous?.let(::key),key(term))
        val backup = keys.associateWith { prefs.getString(it,null) }
        try {
            val clear = prefs.edit()
            keys.forEach { clear.remove(it) }
            check(clear.commit())
            // SQLite INSERT OR REPLACE 在一次写入中替换本账号的全部课程。
            local.saveSchedule(owner, raw, imported)
        } catch (e: Exception) {
            val restore = prefs.edit()
            backup.forEach { (id,value) -> restore.putString(id,value) }
            restore.commit()
            throw e
        }
        CourseReminderScheduler.refresh(app)
        return snapshot(term, imported)
    }
}
