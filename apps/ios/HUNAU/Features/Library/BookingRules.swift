import SwiftUI
import Combine
import QuartzCore

nonisolated struct LibraryHours: Sendable {
    let day:String
    let times:[String]
    let advance:Int
    let minimum:Double
    let maximum:Double
    let pauses:[(String,String)]
    func ends(_ start:String) -> [String] {
        guard !start.isEmpty else { return [] }
        func minutes(_ t:String) -> Int { (Int(t.prefix(2)) ?? 0)*60+(Int(t.suffix(2)) ?? 0) }
        return times.filter { end in
            let length = Double(minutes(end)-minutes(start))/60
            return end > start && length >= minimum && (maximum <= 0 || length <= maximum)
                && !pauses.contains { !$0.0.isEmpty && $0.0 < end && $0.1 > start }
        }
    }
    var starts:[String] { times.filter { !ends($0).isEmpty } }
}
nonisolated func floorNumber(_ name:String) -> Int {
    guard let range = name.range(of:"-?[0-9]+|[一二三四五六七八九十两]+",options:.regularExpression) else { return Int.max }
    let token = String(name[range]).replacingOccurrences(of:"两",with:"二")
    let parts = token.components(separatedBy:"十")
    let n = Int(token) ?? (parts.count == 2 ? (parts[0].first?.wholeNumberValue ?? 1)*10 + (parts[1].first?.wholeNumberValue ?? 0) : token.first?.wholeNumberValue ?? 0)
    return name.uppercased().hasPrefix("B") || name.contains("地下") || name.contains("负") ? -n : n
}
nonisolated func preferredFloor(_ floors:[String]) -> String {
    floors.first { floorNumber($0) == 2 } ?? floors.min { floorNumber($0) < floorNumber($1) } ?? ""
}

extension Array where Element == LibraryCell {
    func availableMatch(_ number: String) -> Bool {
        let matches = filter { $0.number == number }
        return matches.count == 1 && matches[0].available
    }
}

extension Array where Element == LibraryItem {
    func uniqueBookings() -> [LibraryItem] {
        var seen = Set<String>()
        return filter { $0["id"].isEmpty || seen.insert($0["id"]).inserted }
    }
}
