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

internal class TimetableRepository(context: Context) {
    private val prefs = context.getSharedPreferences("schedule", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver

    suspend fun read() = withContext(Dispatchers.IO) {
        val term = prefs.getString("data", null)?.let { runCatching { parseTerm(it) }.getOrNull() }
        TimetableState(term, prefs.getString("imported", "").orEmpty())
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
        val imported = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        prefs.edit().putString("data", raw).putString("imported", imported).apply()
        return TimetableState(term, imported)
    }
}
