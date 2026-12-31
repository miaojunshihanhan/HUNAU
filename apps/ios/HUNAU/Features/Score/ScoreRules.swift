import Foundation

struct CourseFilter: Equatable {
    var term = ""
    var query = ""
    var nature = ""
    var exam = ""

    func matches(_ grade: Grade) -> Bool {
        let key = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return (key.isEmpty || grade.name.localizedCaseInsensitiveContains(key) ||
                grade.fields["课程编号"]?.localizedCaseInsensitiveContains(key) == true) &&
            (nature.isEmpty || grade.fields["课程性质"] == nature) &&
            (exam.isEmpty || grade.fields["考试性质"] == exam)
    }

    func metrics(_ rows: [Grade], selected: String, totals: [String:String]) -> [(String, String)] {
        // 教务系统只提供全量均分，筛选后的统计只能使用当前课程。
        let summary = selected.isEmpty && self == CourseFilter() ? totals : [:]
        var values = [("课程数量", summary["所修门数"] ?? String(rows.count)),
                      ("总学分", summary["所修总学分"] ?? Grade.credits(rows))]
        for key in ["平均学分绩点", "平均成绩"] {
            if let value = summary[key] { values.append((key, value)) }
        }
        return values
    }
}
