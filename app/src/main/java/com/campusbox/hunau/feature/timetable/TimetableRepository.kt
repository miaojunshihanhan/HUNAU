package com.campusbox.hunau.feature.timetable

import android.content.Context
import android.net.Uri
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class TimetableState(val term: Term? = null, val imported: String = "", val message: String = "")

internal class TimetableRepository(context: Context, account: String? = null) {
    private val legacy = context.getSharedPreferences("schedule", Context.MODE_PRIVATE)
    private val prefs = account?.let { context.getSharedPreferences("schedule_${Uri.encode(it)}", Context.MODE_PRIVATE) } ?: legacy
    private val resolver = context.contentResolver

    suspend fun read() = withContext(Dispatchers.IO) {
        val stored = if (prefs.contains("data")) prefs else legacy
        val term = stored.getString("data", null)?.let { runCatching { parseTerm(it) }.getOrNull() }
        TimetableState(term, stored.getString("imported", "").orEmpty())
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
        check(prefs.edit().putString("data", raw).putString("imported", imported).commit())
        return TimetableState(term, imported)
    }
}


