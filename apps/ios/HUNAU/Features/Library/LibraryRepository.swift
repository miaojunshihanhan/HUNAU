import SwiftUI
import Combine
import QuartzCore

nonisolated struct LibraryRepository: Sendable {
    let api: LibraryAPI
    func match(_ scope: [String:String], _ t: LibrarySlot) async throws -> (LibraryItem, LibrarySlot, LibraryGrid) {
        var row = try await api.match(scope,t)
        guard !row["roomId"].isEmpty,!row["seatNum"].isEmpty else { throw LibraryFailure("暂无匹配座位") }
        var actual = t
        if !row["startTime"].isEmpty { actual.start = LibraryAPI.clock(row["startTime"]) }
        if !row["endTime"].isEmpty { actual.end = LibraryAPI.clock(row["endTime"]) }
        let map = try await api.grid(row["roomId"],actual)
        let matches = map.seats.filter { LibraryAPI.normal($0.number) == LibraryAPI.normal(row["seatNum"]) }
        guard matches.count == 1,let seat = matches.first,seat.available else {
            throw LibraryFailure("匹配座位已失效，请重新匹配")
        }
        row.fields["seatNum"] = seat.number
        return (row,actual,map)
    }
}
