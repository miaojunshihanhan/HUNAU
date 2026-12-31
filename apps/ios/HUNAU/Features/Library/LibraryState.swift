import SwiftUI
import Combine
import QuartzCore

enum LibraryTab: Int, CaseIterable { case quick, manual, catalog }
enum LibraryStage: Int { case home, time, result }
enum LibraryMode: Int { case scene, flat, list }

struct BookingSummary {
    let number:String
    let place:String
    let slot:LibrarySlot
    var cancelling = false
}

struct LibraryPrompt {
    let title:String
    let text:String
    var booking:BookingSummary? = nil
    var detail:BookDetail? = nil
    var confirm:(() -> Void)?
}

// 在同一页面切换内容，只有时段和选座步骤使用房间网格。
enum LibraryPage:Equatable {
    case home, history, time, match, seats

    var isResult:Bool { self == .match || self == .seats }
    var showsRoom:Bool { self == .time || isResult }
    var title:String {
        switch self {
        case .home: return "图书馆"
        case .history: return "预约记录"
        case .time: return "预约时段"
        case .match: return "匹配结果"
        case .seats: return "选择座位"
        }
    }
    init(tab:LibraryTab,stage:LibraryStage,history:Bool) {
        if history { self = .history }
        else if stage == .result { self = tab == .quick ? .match : .seats }
        else if stage == .time && tab == .manual { self = .time }
        else { self = .home }
    }
}
