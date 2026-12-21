import Foundation
import CryptoKit

nonisolated enum CampusClock {
    static let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai")!
        return calendar
    }()

    static func format(_ date: Date, _ pattern: String = "yyyy-MM-dd HH:mm") -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.calendar = calendar
        formatter.timeZone = calendar.timeZone
        formatter.dateFormat = pattern
        return formatter.string(from: date)
    }

    static func date(_ value: String) -> Date? {
        let parts = value.components(separatedBy: "-")
        guard parts.count == 3, let y = Int(parts[0]), let m = Int(parts[1]), let d = Int(parts[2]),
              (1...9999).contains(y), (1...12).contains(m), (1...31).contains(d),
              let result = calendar.date(from: DateComponents(year: y, month: m, day: d)),
              calendar.component(.day, from: result) == d else { return nil }
        return result
    }

    static func days(_ n: Int, from date: Date) -> Date {
        calendar.date(byAdding: .day, value: n, to: date)!
    }

    static func id(_ value: String) -> String {
        SHA256.hash(data: Data(value.utf8)).map { String(format: "%02x", $0) }.joined()
    }
}

nonisolated struct SchoolPeriod: Decodable, Sendable {
    let node: Int
    let startTime: String
    let endTime: String

    static let school: [Int: SchoolPeriod] = {
        guard let url = Bundle.main.url(forResource: "periods", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let periods = try? JSONDecoder().decode([SchoolPeriod].self, from: data) else { return [:] }
        return Dictionary(uniqueKeysWithValues: periods.filter { $0.endTime > $0.startTime }.map { ($0.node, $0) })
    }()

    func instant(_ time: String, on day: Date) -> Date? {
        let parts = time.split(separator: ":").compactMap { Int($0) }
        guard parts.count == 2 else { return nil }
        return CampusClock.calendar.date(bySettingHour: parts[0], minute: parts[1], second: 0, of: day)
    }
}

nonisolated struct Lesson: Codable, Hashable, Sendable {
    var name: String
    var room = ""
    var teacher = ""
    var day = 1
    var node = 1
    var length = 2
    var first = 1
    var last = 20
    var type = 0
    var endNode: Int { node + length - 1 }
    var valid: Bool {
        !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
        (1...7).contains(day) && (1...50).contains(node) && (1...(51 - node)).contains(length) &&
        (1...100).contains(first) && (first...100).contains(last) && (0...2).contains(type)
    }
}

nonisolated struct CourseOccurrence: Identifiable, Sendable {
    let lesson: Lesson
    let week: Int
    let date: Date
    let start: Date?
    let end: Date?
    var id: String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = .sortedKeys
        let key = (try? encoder.encode(lesson))?.base64EncodedString() ?? lesson.name
        return CampusClock.id("\(date.timeIntervalSince1970)/\(key)")
    }
    var url: URL { URL(string: "hunau://course?week=\(week)&id=\(id)")! }
}

nonisolated struct CoursePlan: Codable, Sendable {
    static let group = "group.com.campusbox.HUNAU"
    static let widgetKey = "activeCoursePlan"
    var name: String
    var start: Date
    var weeks: Int
    var lessons: [Lesson]

    func week(_ date: Date) -> Int {
        let days = CampusClock.calendar.dateComponents([.day], from: start, to: CampusClock.calendar.startOfDay(for: date)).day ?? 0
        return Int(floor(Double(days) / 7)) + 1
    }

    func occurrences(_ week: Int, times: [Int: SchoolPeriod] = SchoolPeriod.school) -> [CourseOccurrence] {
        guard week >= 1 && week <= weeks else { return [] }
        var seen = Set<Lesson>()
        return lessons.filter {
            $0.valid && $0.first <= week && week <= $0.last &&
            ($0.type == 0 || $0.type == (week.isMultiple(of: 2) ? 2 : 1)) && seen.insert($0).inserted
        }.sorted { ($0.day, $0.node, $0.name) < ($1.day, $1.node, $1.name) }.map { lesson in
            let date = CampusClock.days((week - 1) * 7 + lesson.day - 1, from: start)
            let slots = (lesson.node...lesson.endNode).compactMap { times[$0] }
            let valid = slots.count == lesson.length && zip(slots, slots.dropFirst()).allSatisfy { $0.endTime <= $1.startTime }
            let begin = valid ? slots.first.flatMap { $0.instant($0.startTime, on: date) } : nil
            let end = valid ? slots.last.flatMap { $0.instant($0.endTime, on: date) } : nil
            return CourseOccurrence(lesson: lesson, week: week, date: date, start: begin, end: end)
        }
    }

    static func blocks(_ rows: [CourseOccurrence]) -> [[CourseOccurrence]] {
        var result = [[CourseOccurrence]]()
        var end = 0
        for row in rows {
            if result.last?.first?.lesson.day != row.lesson.day || row.lesson.node > end {
                result.append([])
                end = 0
            }
            result[result.count - 1].append(row)
            end = max(end, row.lesson.endNode)
        }
        return result
    }

    static let colors: [(UInt32, UInt32)] = [
        (0xD5EBDF,0x205640), (0xF1DCE0,0x783D4B), (0xD3E7ED,0x245568), (0xF5E3CE,0x754920),
        (0xDCE6F4,0x344F75), (0xE1E9D3,0x435A2E), (0xF4EBCB,0x69541D), (0xCFE8E5,0x205B56),
        (0xEEDCD3,0x733F32), (0xD4E2CC,0x36562A), (0xE6E6CF,0x575831), (0xDAE3E5,0x374F59)
    ]
    func palette() -> [String: Int] {
        let groups = Dictionary(grouping: lessons, by: \.name)
        var used = [Int: Int]()
        var result = [String: Int]()
        for name in groups.keys.sorted() {
            var adjacent = Set<Int>()
            for other in lessons {
                guard let color = result[other.name] else { continue }
                if groups[name]?.contains(where: {
                    abs($0.day - other.day) <= 1 && $0.node <= other.endNode + 1 && other.node <= $0.endNode + 1 &&
                        $0.first <= other.last && other.first <= $0.last
                }) == true { adjacent.insert(color) }
            }
            func rank(_ i: Int) -> (Int, Int, Int) { (adjacent.contains(i) ? 1 : 0, used[i] ?? 0, i) }
            let index = Self.colors.indices.min { rank($0) < rank($1) } ?? 0
            result[name] = index
            used[index, default: 0] += 1
        }
        return result
    }
}
