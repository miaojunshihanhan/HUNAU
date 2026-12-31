package com.campusbox.hunau.feature.library

import com.campusbox.hunau.core.session.CampusSession
import org.json.JSONObject

private fun JSONObject.room(id: String = s("id")) = LibraryRoom(
    id, (levels + listOf("capacity", "openTime", "statusName")).associateWith { s(it) },
    s("reserveBeforeDay").toIntOrNull()
)

internal fun JSONObject.booking() = BookingRecord(
    s("id"), s("roomId"), s("seatNum"), optInt("status", -1), place, s("startTime"), s("endTime")
)

internal class LibraryRepository(session: CampusSession) {
    val api = LibraryApi(session)

    fun rooms(day: String) = api.rooms(day).map { it.room() }

    fun match(scope: Map<String, String>, requested: Slot, rooms: List<LibraryRoom>): MatchedSeat {
        val row = api.match(scope, requested)
        val slot = requested.copy(start = clock(row.s("startTime")).ifBlank { requested.start },
            end = clock(row.s("endTime")).ifBlank { requested.end })
        val id = row.s("roomId")
        val number = row.s("seatNum")
        check(id.isNotBlank() && number.isNotBlank()) { "暂无匹配座位" }
        val grid = api.grid(id, slot.day, slot)
        val seat = grid.seats.singleOrNull { it.num.trimStart('0') == number.trimStart('0') }
        check(seat != null && seat.status() == "可预约") { "匹配座位已失效，请重新匹配" }
        // 部分响应只给出房间编号，从当前房间列表补齐位置。
        rooms.firstOrNull { it.id == id }?.let { room ->
            levels.forEach { if (row.s(it).isBlank()) row.put(it, room.s(it)) }
        }
        return MatchedSeat(row.room(id), slot, grid, seat.num)
    }
}

internal data class MatchedSeat(val room: LibraryRoom, val slot: Slot, val grid: Layout, val number: String)
