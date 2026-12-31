import Foundation

enum CampusDestination: String, CaseIterable, Hashable, Identifiable {
    case card
    case timetable
    case water
    case electricity
    case recharge
    case transactions
    case repair
    case leave, survey, bus
    case score
    case homework
    case notices
    case library
    case profile

    var id: String { rawValue }

    var shortTitle: String { self == .survey ? "问卷" : title }

    var title: String {
        switch self {
        case .card: return "门禁码"
        case .timetable: return "课表"
        case .water: return "用水服务"
        case .electricity: return "宿舍电费"
        case .recharge: return "校园卡充值"
        case .transactions: return "消费记录"
        case .repair: return "后勤报修"
        case .survey: return "假期去向问卷"
        case .bus: return "校园巴士"
        case .leave: return "请假申请"
        case .score: return "成绩查询"
        case .homework: return "课程作业"
        case .notices: return "学习通知"
        case .library: return "图书馆"
        case .profile: return "更多"
        }
    }

    var symbolName: String {
        switch self {
        case .card: return "qrcode"
        case .timetable: return "calendar"
        case .water: return "drop"
        case .electricity: return "bolt"
        case .recharge: return "yensign"
        case .transactions: return "receipt"
        case .repair: return "wrench.and.screwdriver"
        case .survey: return "list.clipboard"
        case .bus: return "bus"
        case .leave: return "doc.text"
        case .score: return "medal"
        case .homework: return "book"
        case .notices: return "bell"
        case .library: return "books.vertical"
        case .profile: return "ellipsis"
        }
    }

    var assetName: String? {
        switch self {
        case .card: return "service_qr"
        case .timetable: return "service_calendar"
        case .water: return "service_water"
        case .electricity: return "service_bolt"
        case .recharge: return "service_yuan"
        case .transactions: return "service_receipt"
        case .repair: return "service_wrench"
        case .survey: return "service_survey"
        case .bus: return "service_bus"
        case .leave: return "service_leave"
        case .score: return "service_medal"
        case .homework: return "service_book"
        case .notices: return "service_bell"
        case .library: return "service_book"
        case .profile: return nil
        }
    }
}

extension CampusDestination {
    static let groups: [(String, [CampusDestination])] = [
        ("校园卡服务", [.card, .recharge, .transactions]),
        ("生活服务", [.water, .electricity, .repair, .bus]),
        ("教务服务", [.timetable, .score, .notices, .homework]),
        ("学工服务", [.library, .leave, .survey])
    ]
    static let available = groups.flatMap { $0.1 }

    static func dock(_ value: String?) -> [Self] {
        guard let value else { return [.card, .timetable] }
        var result = [Self]()
        for key in value.split(separator: ",") {
            let label = ["考试安排", "学习通通知"].contains(String(key)) ? "学习通知" : String(key)
            if let item = available.first(where: { $0.rawValue == label || $0.title == label }), !result.contains(item) {
                result.append(item)
                if result.count == 3 { break }
            }
        }
        return result
    }
}
