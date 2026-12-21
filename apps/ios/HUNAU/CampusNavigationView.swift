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
    case leave
    case score
    case homework
    case notices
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
        case .leave: return "请假申请"
        case .score: return "成绩查询"
        case .homework: return "课程作业"
        case .notices: return "学习通知"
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
        case .leave: return "doc.text"
        case .score: return "medal"
        case .homework: return "book"
        case .notices: return "bell"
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
        case .leave: return "service_leave"
        case .score: return "service_medal"
        case .homework: return "service_book"
        case .notices: return "service_bell"
        case .profile: return nil
        }
    }
}

struct CampusNavigationView: View {
    @EnvironmentObject private var environment: HUNAUEnvironment
    let session: CampusSession
    let onSignOut: () -> Void

    @State private var selectedDock: CampusDestination = .card
    @State private var navigationPath = NavigationPath()
    @State private var account = ""
    @State private var holder = CampusCardHolder()

    private let allServices = CampusDestination.allCases.filter { $0 != .profile }

    private var dockItems: [CampusDestination] {
        let stored = environment.localStore.setting("dock_order")?
            .split(separator: ",")
            .compactMap { key in
                allServices.first { $0.title == String(key) || ($0 == .notices && String(key) == "学习通通知") }
            }
            .reduce(into: [CampusDestination]()) { result, item in
                if !result.contains(item) { result.append(item) }
            } ?? []
        let selected = Array(stored.prefix(3))
        let defaults = [CampusDestination.card, .timetable]
        let items = selected.isEmpty ? defaults : selected
        return (items + [.profile]).prefix(4).map { $0 }
    }

    var body: some View {
        NavigationStack(path: $navigationPath) {
            rootPage
                .navigationDestination(for: CampusDestination.self) { destination in
                    CampusDestinationPlaceholderView(destination: destination, account: account)
                }
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    if navigationPath.isEmpty {
                        CampusDock(items: dockItems, selected: $selectedDock)
                    }
                }
        }
        .animation(.easeInOut(duration: 0.24), value: selectedDock)
        .task {
            account = session.account
            holder = await session.holder
            if !dockItems.contains(selectedDock) {
                selectedDock = dockItems.first ?? .card
            }
        }
        .onChange(of: selectedDock) { _ in
            if !navigationPath.isEmpty { navigationPath = NavigationPath() }
        }
        .toolbar {
            if navigationPath.isEmpty {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button("退出登录", action: onSignOut)
                        .font(HUNAUTypography.labelMedium)
                }
            }
        }
        .hunauBackground()
    }

    @ViewBuilder
    private var rootPage: some View {
        if selectedDock == .profile {
            CampusMoreView(account: account, name: holder.name, services: allServices) { destination in
                navigationPath.append(destination)
            }
        } else {
            CampusDestinationPlaceholderView(destination: selectedDock, account: account, holder: holder)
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
                                Text(item.title)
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
    let account: String
    let name: String?
    let services: [CampusDestination]
    let open: (CampusDestination) -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                CampusProfileCard(account: account, name: name)
                ForEach(groupedServices) { group in
                    VStack(alignment: .leading, spacing: 8) {
                        Text(group.title)
                            .font(.system(size: 22, weight: .bold))
                            .padding(.horizontal, 16)
                            .padding(.top, 8)
                        LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()), GridItem(.flexible())], spacing: 4) {
                            ForEach(group.services) { service in
                                Button { open(service) } label: {
                                    VStack(spacing: 6) {
                                        CampusServiceIcon(destination: service, size: 28)
                                        Text(service.title)
                                            .font(HUNAUTypography.labelLarge)
                                            .foregroundStyle(HUNAUColors.onSurface)
                                            .lineLimit(2)
                                            .multilineTextAlignment(.center)
                                    }
                                    .frame(maxWidth: .infinity, minHeight: 104)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(8)
                        .campusGlass()
                    }
                }
                VStack(alignment: .leading, spacing: 0) {
                    Label("设置", systemImage: "gearshape")
                        .font(HUNAUTypography.titleMedium)
                        .padding(16)
                    Text("导航编辑和账户设置将在后续模块接入")
                        .font(HUNAUTypography.bodyMedium)
                        .foregroundStyle(HUNAUColors.onSurfaceVariant)
                        .padding(.horizontal, 16)
                        .padding(.bottom, 16)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .campusGlass()
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 24)
        }
        .toolbar(.hidden, for: .navigationBar)
    }

    private var groupedServices: [CampusServiceGroup] {
        let groups = [
            CampusServiceGroup(title: "教务服务", services: services.filter { [.timetable, .score, .homework, .notices].contains($0) }),
            CampusServiceGroup(title: "校园服务", services: services.filter { ![.timetable, .score, .homework, .notices].contains($0) })
        ]
        return groups.filter { !$0.services.isEmpty }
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
                .font(.system(size: 32, weight: .bold))
                .foregroundStyle(.black)
            Text(account.isEmpty ? "" : account)
                .font(.system(size: 20, weight: .medium))
                .foregroundStyle(HUNAUColors.primary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 24)
        .padding(.vertical, 28)
        .campusGlass(radius: 28)
    }
}

private struct CampusServiceGroup: Identifiable {
    let title: String
    let services: [CampusDestination]
    var id: String { title }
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
