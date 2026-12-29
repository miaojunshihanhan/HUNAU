import SwiftUI
import UIKit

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
        case .library: return "图书馆预约"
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
    static let available = groups.flatMap { $0.1 }.filter { $0 != .library }

    static func dock(_ value: String?) -> [Self] {
        guard let value else { return [.card, .timetable] }
        var result = [Self]()
        for key in value.split(separator: ",") {
            let label = ["考试安排", "学习通通知"].contains(String(key)) ? "学习通知" : String(key)
            if let item = available.first(where: { $0.title == label }), !result.contains(item) {
                result.append(item)
                if result.count == 3 { break }
            }
        }
        return result
    }
}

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
            CampusDestinationPlaceholderView(destination: destination, account: session.account, holder: holder)
        }
    }
}

private struct CampusDock: View {
    let items: [CampusDestination]
    @Binding var selected: CampusDestination

    @GestureState private var dragTranslation: CGFloat = 0
    @GestureState private var touchLocation: CGPoint? = nil

    var body: some View {
        // Mirrors LiquidBottomTabs from the reference project with a compact,
        // floating 68pt capsule, 4pt inset, a moving 60pt selected lens, and damped paging.
        GeometryReader { proxy in
            let tabWidth = max((proxy.size.width - 8) / CGFloat(max(items.count, 1)), 1)
            let selectedIndex = items.firstIndex(of: selected) ?? 0
            let selectedX = 4 + CGFloat(selectedIndex) * tabWidth
            let minDragX = -CGFloat(selectedIndex) * tabWidth
            let maxDragX = CGFloat(max(items.count - selectedIndex - 1, 0)) * tabWidth
            let dragX = min(max(dragTranslation, minDragX), maxDragX)
            let isPressed = touchLocation != nil
            let panelScale = 1 + (16 / max(proxy.size.width, 1)) * (isPressed ? 1 : 0)
            let indicatorScale: CGFloat = isPressed ? 78.0 / 56.0 : 1.0
            let indicatorHeight: CGFloat = 56
            let indicatorScaledWidth = tabWidth * indicatorScale
            let rawIndicatorX = selectedX + dragX - (indicatorScaledWidth - tabWidth) / 2
            let indicatorX = min(
                max(rawIndicatorX, 4),
                max(4, proxy.size.width - 4 - indicatorScaledWidth)
            )

            ZStack(alignment: .leading) {
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(
                            LinearGradient(
                                colors: [
                                    Color.white.opacity(0.70),
                                    Color(red: 236 / 255, green: 246 / 255, blue: 242 / 255).opacity(0.62)
                                ],
                                startPoint: .leading,
                                endPoint: .trailing
                            )
                        )
                        .overlay(Capsule().stroke(.white.opacity(0.72), lineWidth: 0.8))

                    HStack(spacing: 0) {
                        ForEach(items) { item in
                            let itemIndex = items.firstIndex(of: item) ?? 0
                            let itemCenter = 4 + CGFloat(itemIndex) * tabWidth + tabWidth / 2
                            let indicatorCenter = indicatorX + indicatorScaledWidth / 2
                            let isInsideIndicator = abs(itemCenter - indicatorCenter) <= tabWidth / 2
                            Button {
                                guard selected != item else { return }
                                withAnimation(.interactiveSpring(response: 0.42, dampingFraction: 0.78)) {
                                    selected = item
                                }
                            } label: {
                                Text(item == .survey ? "问卷" : item.title)
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundStyle(isInsideIndicator ? HUNAUColors.primary : HUNAUColors.onSurfaceVariant)
                                    .lineLimit(1)
                                    .frame(width: tabWidth, height: 60)
                                    .contentShape(Capsule())
                                    .scaleEffect(CGFloat(selected == item ? (isPressed ? 1.0 : 1.04) : 1.0))
                            }
                            .buttonStyle(CampusDockButtonStyle())
                            .accessibilityLabel(item.title)
                            .accessibilityAddTraits(selected == item ? .isSelected : [])
                        }
                    }
                }
                .clipShape(Capsule())
                .padding(4)

                CampusDockSelectionSurface(isPressed: isPressed)
                    .allowsHitTesting(false)
                    .frame(width: tabWidth, height: indicatorHeight)
                    .offset(x: indicatorX)
                    .scaleEffect(indicatorScale)
                    .animation(.interactiveSpring(response: 0.42, dampingFraction: 0.78), value: selected)
                    .animation(.interactiveSpring(response: 0.28, dampingFraction: 0.84), value: dragTranslation)
                    .animation(.spring(response: 0.34, dampingFraction: 0.78), value: isPressed)

            }
            .frame(height: 68)
            .contentShape(Capsule())
            .scaleEffect(panelScale)
            .animation(.spring(response: 0.34, dampingFraction: 0.78), value: isPressed)
            .simultaneousGesture(
                DragGesture(minimumDistance: 0)
                    .updating($dragTranslation) { value, state, _ in
                        state = value.translation.width
                    }
                    .updating($touchLocation) { value, state, _ in
                        state = value.location
                    }
                    .onEnded { value in
                        let predicted = value.predictedEndTranslation.width
                        let distance = abs(predicted) > abs(value.translation.width) ? predicted : value.translation.width
                        guard let currentIndex = items.firstIndex(of: selected),
                              abs(distance) > tabWidth * 0.24 else { return }
                        let pageCount = max(1, Int((abs(distance) / tabWidth).rounded()))
                        let direction = distance < 0 ? 1 : -1
                        let nextIndex = min(max(currentIndex + direction * pageCount, 0), items.count - 1)
                        guard nextIndex != currentIndex else { return }
                        withAnimation(.interactiveSpring(response: 0.42, dampingFraction: 0.78)) {
                            selected = items[nextIndex]
                        }
                    }
            )
        }
        .frame(height: 68)
        .frame(maxWidth: 340)
        .frame(maxWidth: .infinity)
        .shadow(color: .black.opacity(0.18), radius: 12, y: 6)
        .shadow(color: HUNAUColors.primary.opacity(0.10), radius: 4, y: 2)
        .padding(.horizontal, 16)
        .padding(.bottom, 22)
        .offset(y: -4)
    }
}

private struct CampusDockSelectionSurface: View {
    let isPressed: Bool

    var body: some View {
        Capsule()
            .fill(Color.white.opacity(isPressed ? 0.055 : 0.075))
            .overlay(Capsule().stroke(.white.opacity(0.82), lineWidth: 0.8))
            .shadow(color: .black.opacity(0.10), radius: 5, y: 2)
    }
}

private struct CampusLiquidGlassSurface: UIViewRepresentable {
    let style: LiquidGlass
    let cornerRadius: CGFloat
    let touchPoint: CGPoint?

    func makeUIView(context: Context) -> LiquidGlassView {
        let view = LiquidGlassView(style)
        view.isUserInteractionEnabled = false
        view.clipsToBounds = true
        view.layer.cornerCurve = .continuous
        view.layer.cornerRadius = cornerRadius
        return view
    }

    func updateUIView(_ view: LiquidGlassView, context: Context) {
        view.layer.cornerRadius = cornerRadius
        view.touchPoint = touchPoint
        view.setNeedsDisplay()
    }
}

private struct CampusLiquidLensSurface: UIViewRepresentable {
    let isLifted: Bool
    let touchPoint: CGPoint?

    func makeUIView(context: Context) -> LiquidLensView {
        let view = LiquidLensView()
        view.restingBackgroundColor = UIColor.white.withAlphaComponent(0.3)
        view.layer.cornerCurve = .continuous
        view.isUserInteractionEnabled = false
        view.touchPoint = touchPoint
        return view
    }

    func updateUIView(_ view: LiquidLensView, context: Context) {
        view.touchPoint = touchPoint
        view.setLifted(isLifted, animated: true, alongsideAnimations: nil, completion: nil)
    }
}

private struct CampusDockButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.98 : 1)
            .animation(.spring(response: 0.22, dampingFraction: 0.78), value: configuration.isPressed)
    }
}

private struct CampusMoreView: View {
    @EnvironmentObject private var environment: HUNAUEnvironment
    let account: String
    let name: String?
    @Binding var shortcuts: [CampusDestination]
    let open: (CampusDestination) -> Void
    let logout: () -> Void
    @State private var editing = false
    @State private var expanded = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                CampusProfileCard(account: account, name: name)
                ForEach(CampusDestination.groups, id: \.0) { group in
                    VStack(alignment: .leading, spacing: 8) {
                        Text(group.0).font(HUNAUTypography.titleMedium)
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 4), count: 3), spacing: 4) {
                            ForEach(group.1) { service in
                                Button { open(service) } label: {
                                    VStack(spacing: 6) {
                                        CampusServiceIcon(destination: service, size: 24)
                                        Text(service.title).font(HUNAUTypography.labelLarge)
                                            .multilineTextAlignment(.center)
                                    }
                                    .frame(maxWidth: .infinity, minHeight: 88)
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(CampusPressStyle())
                                .disabled(service == .library)
                                .opacity(service == .library ? 0.45 : 1)
                            }
                        }
                    }
                    .padding(12).campusGlass()
                }
                DisclosureGroup(isExpanded: $expanded) {
                    Button { editing = true } label: {
                        Label("编辑底部导航", systemImage: "slider.horizontal.3")
                            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                    }
                    UpdateSettings()
                    Button(role: .destructive, action: logout) {
                        Label("退出登录", systemImage: "rectangle.portrait.and.arrow.right")
                            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                    }
                    Link("GitHub 开源链接", destination: URL(string: UpdateCenter.repository)!).frame(minHeight: 48)
                } label: {
                    Label("设置", systemImage: "gearshape").frame(minHeight: 56)
                }
                .padding(.horizontal, 16).campusGlass()
                .animation(.easeInOut(duration: 0.24), value: expanded)
            }
            .padding(.horizontal, 16).padding(.vertical, 24)
        }
        .sheet(isPresented: $editing) {
            DockEditor(draft: shortcuts) { values in
                shortcuts = values
                environment.localStore.setSetting("dock_order", value: values.map(\.title).joined(separator: ","))
            }
        }
    }
}

private struct DockEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State var draft: [CampusDestination]
    let save: ([CampusDestination]) -> Void

    var body: some View {
        CampusDetailSheet(title: "编辑底部导航", closeTitle: "取消", onConfirm: {
            save(draft)
            dismiss()
        }) {
            List {
                Section {
                    Text((draft + [.profile]).map(\.title).joined(separator: "  ·  "))
                    ForEach(draft) { item in
                        Toggle(item.title, isOn: Binding(get: { true }, set: { _ in draft.removeAll { $0 == item } }))
                    }
                    .onMove { draft.move(fromOffsets: $0, toOffset: $1) }
                } header: { Text("已启用 \(draft.count) / 3") }
                Section {
                    ForEach(CampusDestination.available.filter { !draft.contains($0) }) { item in
                        Toggle(item.title, isOn: Binding(get: { false }, set: { _ in draft.append(item) }))
                            .disabled(draft.count >= 3)
                    }
                }
            }
            .environment(\.editMode, .constant(.active))
        }
    }
}

private struct CampusProfileCard: View {
    let account: String
    let name: String?

    private var displayName: String {
        guard let name, !name.isEmpty else { return "校园账号" }
        return name
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(displayName)
                .font(HUNAUTypography.titleLarge)
                .foregroundStyle(.black)
            Text(account.isEmpty ? "" : account)
                .font(HUNAUTypography.labelLarge)
                .foregroundStyle(HUNAUColors.primary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 24)
        .padding(.vertical, 28)
        .campusGlass(radius: 28)
    }
}

private struct CampusServiceIcon: View {
    let destination: CampusDestination
    let size: CGFloat

    var body: some View {
        Group {
            if let assetName = destination.assetName {
                Image(assetName)
                    .resizable()
                    .renderingMode(.template)
            } else {
                Image(systemName: destination.symbolName)
                    .resizable()
                    .scaledToFit()
            }
        }
        .scaledToFit()
        .frame(width: size, height: size)
        .foregroundStyle(HUNAUColors.primary)
        .accessibilityHidden(true)
    }
}

private struct CampusDestinationPlaceholderView: View {
    let destination: CampusDestination
    let account: String
    var holder = CampusCardHolder()

    var body: some View {
        ScrollView {
            VStack(spacing: 16) {
                CampusHeader(title: destination.title, name: holder.name, studentNumber: holder.studentNumber ?? account)
                VStack(spacing: 12) {
                    CampusServiceIcon(destination: destination, size: 38)
                    Text("导航已接通")
                        .font(HUNAUTypography.titleMedium)
                    Text("“\(destination.title)”业务页面将在后续移植任务中接入。")
                        .font(HUNAUTypography.bodyMedium)
                        .foregroundStyle(HUNAUColors.onSurfaceVariant)
                        .multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity)
                .padding(28)
                .campusGlass()
            }
            .padding(16)
        }
        .navigationTitle(destination.title)
        .navigationBarTitleDisplayMode(.inline)
    }
}
