import SwiftUI
import UIKit

struct CampusNavigationView: View {
    @EnvironmentObject private var environment: HUNAUEnvironment
    @EnvironmentObject private var study: StudyCenter
    let session: CampusSession
    let onSignOut: () -> Void

    @State private var surveyTitle: String?
    @State private var selectedDock: CampusDestination?
    @State private var navigationPath = [CampusDestination]()
    @State private var shortcuts = [CampusDestination]()
    @State private var holder = CampusCardHolder()
    @StateObject private var card = DoorCardModel()
    @StateObject private var water = WaterModel()
    @StateObject private var recharge = RechargeModel()
    @StateObject private var scores = ScoreModel()
    private var dockItems: [CampusDestination] { shortcuts + [.profile] }

    var body: some View {
        NavigationStack(path: $navigationPath) {
            Group {
                if let selectedDock {
                    page(selectedDock)
                        .toolbar(.hidden, for: .navigationBar)
                        .toolbarBackground(.hidden, for: .navigationBar)
                }
            }
            .navigationDestination(for: CampusDestination.self) { destination in
                page(destination)
                    .environment(\.isPushedService, true)
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar(destination == .bus ? .hidden : .visible, for: .navigationBar)
                    .toolbarBackground(.hidden, for: .navigationBar)
                    .hunauBackground()
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if navigationPath.isEmpty, selectedDock != nil {
                    CampusDock(items: dockItems, selected: Binding(
                        get: { selectedDock ?? .profile }, set: { selectedDock = $0 }
                    ))
                }
            }
            .hunauBackground()
        }
        .animation(.easeInOut(duration: 0.24), value: selectedDock)
        .task {
            shortcuts = CampusDestination.dock(environment.localStore.setting("dock_order"))
            selectedDock = dockItems.first
            holder = await session.holder
            routeLink()
        }
        .task { await scores.prepare(environment.services(session)) }
        .onChange(of: study.link) { _ in routeLink() }
    }

    private func routeLink() {
        guard selectedDock != nil, let link = study.link else { return }
        let target: CampusDestination = link.host == "course" ? .timetable : .homework
        if navigationPath.last == target { return }
        navigationPath = []
        open(target)
    }

    private func open(_ destination: CampusDestination) {
        if dockItems.contains(destination) { selectedDock = destination }
        else { navigationPath.append(destination) }
    }

    @ViewBuilder private func page(_ destination: CampusDestination) -> some View {
        let client = environment.services(session)
        switch destination {
        case .profile:
            CampusMoreView(account: holder.studentNumber ?? session.account, name: holder.name, shortcuts: $shortcuts, open: open, logout: onSignOut)
                .task { holder = await session.holder }
                .refreshable { holder = await session.holder }
        case .card:
            DoorCardView(client: client, model: card)
        case .timetable:
            TimetableView(client: client)
        case .score:
            ScoreView(client: client, model: scores)
        case .notices:
            NoticeView(client: client, homework: {
                if dockItems.contains(.homework) { navigationPath.removeAll() }
                open(.homework)
            }, survey: { title in
                surveyTitle = title
                // 先退回上一级，等导航栈更新后再打开问卷，避免返回时再次进入通知。
                if navigationPath.last == .notices { navigationPath.removeLast() }
                Task { @MainActor in
                    await Task.yield()
                    open(.survey)
                }
            })
        case .homework:
            HomeworkView()
        case .leave:
            LeaveView(client: client)
        case .survey:
            SurveyView(client: client, noticeTitle: $surveyTitle).id(session.account)
        case .bus:
            BusView()
        case .water:
            WaterView(client: client, model: water)
        case .electricity:
            ElectricityView(client: client)
        case .recharge:
            RechargeView(client: client, model: recharge)
        case .transactions:
            TransactionsView(client: client)
        case .repair:
            RepairView(client: client)
        case .library:
            LibraryView(client: client)
        }
    }
}
