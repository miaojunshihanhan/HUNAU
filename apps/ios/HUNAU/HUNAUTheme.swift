import SwiftUI

/// Shared visual tokens translated from the Android Material theme.
enum HUNAUColors {
    static let primary = Color(hex: 0x165744)
    static let surface = Color(hex: 0xF7F9F5)
    static let onSurface = Color(hex: 0x14251E)
    static let onSurfaceVariant = Color(hex: 0x40564B)
    static let glassTint = Color(hex: 0xCEE5D8)
    static let action = Color(hex: 0x2E7D32)
    static let success = Color(hex: 0x17673C)
    static let failure = Color(hex: 0xAA2525)
    static let pending = Color(hex: 0x914B00)
    static let progress = Color(hex: 0x245580)
}

enum HUNAUTypography {
    static let titleLarge = Font.system(.title2, design: .rounded, weight: .semibold)
    static let titleMedium = Font.system(.headline, design: .rounded, weight: .bold)
    static let bodyLarge = Font.system(.body, design: .rounded)
    static let bodyMedium = Font.system(.subheadline, design: .rounded)
    static let bodySmall = Font.system(.footnote, design: .rounded)
    static let labelLarge = Font.system(.subheadline, design: .rounded, weight: .medium)
    static let labelMedium = Font.system(.caption, design: .rounded, weight: .medium)
    static let labelSmall = Font.system(.caption2, design: .rounded)
    static let headlineMedium = Font.system(.largeTitle, design: .rounded, weight: .bold)
}

struct HUNAUThemeModifier: ViewModifier {
    func body(content: Content) -> some View {
        content
            .tint(HUNAUColors.primary)
            .font(HUNAUTypography.bodyLarge)
            .foregroundStyle(HUNAUColors.onSurface)
    }
}

extension View {
    /// Applies the fixed light theme used by the Android application.
    func hunauTheme() -> some View {
        modifier(HUNAUThemeModifier())
    }

    /// 背景铺满系统栏，前景保留安全区。原生滚动视图自行管理首尾内容和键盘避让。
    func hunauBackground() -> some View {
        frame(maxWidth: .infinity, maxHeight: .infinity)
            .background {
                HUNAUColors.surface
                    .overlay {
                        LinearGradient(
                            colors: [HUNAUColors.primary.opacity(0.035), .clear, HUNAUColors.primary.opacity(0.06)],
                            startPoint: .top, endPoint: .bottom
                        )
                    }
                    .ignoresSafeArea(.container)
            }
    }

    /// Reusable translucent card surface. Material supplies the iOS equivalent
    /// of the Android blur and the gradient keeps the light glass tint stable.
    func campusGlass(radius: CGFloat = 20, shadow: Bool = false) -> some View {
        modifier(CampusGlassModifier(radius: radius, shadow: shadow))
    }
}

struct CampusGlassModifier: ViewModifier {
    let radius: CGFloat
    let shadow: Bool

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        Group {
            if #available(iOS 26.0, *) {
                // Android's drawBackdrop + lens pair maps to the system Liquid
                // Glass surface on current iOS. interactive() adds the same
                // touch-responsive highlight used by the Android backdrop.
                content
                    .glassEffect(
                        .regular.tint(HUNAUColors.glassTint.opacity(0.34)).interactive(),
                        in: shape
                    )
                    .overlay(shape.stroke(.white.opacity(0.78), lineWidth: 0.8))
            } else {
                content
                    .background {
                        shape.fill(.ultraThinMaterial)
                        shape.fill(
                            LinearGradient(
                                colors: [.white.opacity(0.70), HUNAUColors.surface.opacity(0.34), HUNAUColors.glassTint.opacity(0.24)],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                    }
                    .overlay {
                        shape.stroke(.white.opacity(0.76), lineWidth: 0.8)
                        shape.fill(
                            LinearGradient(
                                colors: [.white.opacity(0.24), .clear, HUNAUColors.glassTint.opacity(0.10)],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                        .blendMode(.screen)
                    }
            }
        }
            .clipShape(shape)
            .shadow(color: .black.opacity(shadow ? 0.12 : 0.04), radius: shadow ? 5 : 2, y: shadow ? 2 : 1)
    }
}

struct CampusPressStyle: ButtonStyle {
    var radius: CGFloat = 14
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.985 : 1)
            .overlay(shape.stroke(.black.opacity(configuration.isPressed ? 0.16 : 0), lineWidth: 1))
            .animation(reduceMotion ? nil : .spring(response: 0.22, dampingFraction: 0.82), value: configuration.isPressed)
    }
}

struct CampusGlassButton: View {
    let label: String
    let action: () -> Void
    var enabled = true
    var compact = false
    var checked: Bool?

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(compact && checked != nil ? HUNAUTypography.labelMedium : HUNAUTypography.labelLarge)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, compact && checked != nil ? 3 : 12)
                .padding(.vertical, 8)
                .frame(minHeight: compact ? 48 : 52)
                .foregroundStyle(HUNAUColors.primary)
                .background(checked == true ? HUNAUColors.primary.opacity(0.10) : .clear)
                .overlay {
                    if checked == true {
                        RoundedRectangle(cornerRadius: 48, style: .continuous)
                            .stroke(HUNAUColors.primary, lineWidth: 1)
                    }
                }
        }
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.38)
        .campusGlass(radius: 48)
        .buttonStyle(CampusPressStyle(radius: 48))
        .accessibilityAddTraits(checked == true ? .isSelected : [])
    }
}

struct CampusActionButton: View {
    let label: String
    let action: () -> Void
    var enabled = true
    var destructive = false

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(HUNAUTypography.titleMedium)
                .frame(maxWidth: .infinity, minHeight: 48)
                .padding(.horizontal, 16)
                .foregroundStyle(.white)
                .background(destructive ? Color.red : HUNAUColors.action)
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.38)
        .buttonStyle(CampusPressStyle(radius: 14))
    }
}

private struct PushedServiceKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    var isPushedService: Bool {
        get { self[PushedServiceKey.self] }
        set { self[PushedServiceKey.self] = newValue }
    }
}

struct ServiceTopBar<Actions: View>: View {
    @Environment(\.isPushedService) private var pushed
    var title: String? = nil
    @ViewBuilder let actions: () -> Actions

    var body: some View {
        VStack(spacing: 10) {
            if let title { CampusHeader(title: title) }
            if pushed {
                Color.clear.frame(height: 0).toolbar {
                    ToolbarItem(placement: .navigationBarTrailing) {
                        HStack(spacing: 0) { actions() }
                    }
                }
            } else {
                HStack {
                    Spacer(minLength: 0)
                    actions()
                }
            }
        }
    }
}

struct RecordActions: View {
    let refreshLabel: String
    let refresh: () -> Void
    let createLabel: String
    let create: () -> Void
    let busy: Bool

    var body: some View {
        CampusIconAction(label: refreshLabel, action: refresh, enabled: !busy) {
            Image("refresh").resizable().frame(width: 22, height: 22)
        }
        Button(createLabel, action: create).buttonStyle(.plain).foregroundStyle(HUNAUColors.primary).frame(minHeight: 44).disabled(busy)
            .fixedSize(horizontal: true, vertical: false)
    }
}

struct CampusIconAction<Label: View>: View {
    let label: String
    let action: () -> Void
    var enabled = true
    @ViewBuilder let content: () -> Label

    var body: some View {
        Button(action: action) {
            content()
                .frame(width: 48, height: 48)
                .contentShape(Rectangle())
        }
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.38)
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

struct CampusRefreshAction: View {
    let label: String
    var enabled = true
    let action: () -> Void

    var body: some View {
        CampusIconAction(label: label, action: action, enabled: enabled) {
            Image(systemName: "arrow.clockwise")
                .font(.system(size: 21, weight: .medium))
                .frame(width: 24, height: 24, alignment: .center)
        }
    }
}

struct CampusTextField: View {
    @Binding var text: String
    let label: String
    var enabled = true
    var axis: Axis = .horizontal
    var secure = false

    var body: some View {
        ZStack(alignment: .topLeading) {
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(.clear)
                .campusGlass(radius: 16)

            Group {
                if secure {
                    SecureField(label, text: $text)
                } else if axis == .vertical {
                    TextEditor(text: $text)
                        .scrollContentBackground(.hidden)
                } else {
                    TextField(label, text: $text)
                }
            }
            .font(HUNAUTypography.bodyLarge)
            .foregroundStyle(HUNAUColors.onSurface)
            .disabled(!enabled)
            .padding(.horizontal, 14)
            .padding(.top, axis == .vertical ? 14 : 11)
            .padding(.bottom, 10)
            .frame(minHeight: axis == .vertical ? 110 : 56)
        }
        .frame(minHeight: axis == .vertical ? 110 : 56)
        .overlay(alignment: .topLeading) {
            if !text.isEmpty {
                Text(label)
                    .font(HUNAUTypography.labelSmall)
                    .foregroundStyle(HUNAUColors.onSurfaceVariant)
                    .padding(.horizontal, 5)
                    .background(HUNAUColors.surface.opacity(0.92))
                    .offset(x: 12, y: -7)
            }
        }
        .opacity(enabled ? 1 : 0.55)
    }
}

struct CampusHeader: View {
    let title: String
    var name: String?
    var studentNumber: String?

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 12) {
                Text("湖南农业大学")
                    .font(HUNAUTypography.labelLarge)
                    .foregroundStyle(HUNAUColors.primary)
                Text(title)
                    .font(HUNAUTypography.headlineMedium)
                    .foregroundStyle(HUNAUColors.onSurface)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if name != nil || studentNumber != nil {
                VStack(alignment: .trailing, spacing: 2) {
                    if let name { Text(name) }
                    if let studentNumber { Text(studentNumber) }
                }
                .font(HUNAUTypography.labelLarge)
                .foregroundStyle(HUNAUColors.primary)
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .campusGlass()
    }
}

struct CampusRecordTabs: View {
    let folders: [String]
    @Binding var selected: Int
    var enabled = true

    var body: some View {
        HStack(spacing: 4) {
            ForEach(Array(folders.enumerated()), id: \.offset) { index, folder in
                Button {
                    withAnimation(.easeInOut(duration: 0.2)) { selected = index }
                } label: {
                    Text(folder)
                        .font(HUNAUTypography.labelLarge)
                        .foregroundStyle(selected == index ? HUNAUColors.primary : HUNAUColors.onSurfaceVariant)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background(selected == index ? HUNAUColors.primary.opacity(0.12) : .clear)
                        .clipShape(Capsule())
                }
                .disabled(!enabled)
                .buttonStyle(.plain)
            }
        }
        .padding(4)
        .background(HUNAUColors.surface.opacity(0.78), in: Capsule())
        .campusGlass(radius: 48)
    }
}

struct CampusDialogCard<Content: View>: View {
    @ViewBuilder let content: () -> Content

    var body: some View {
        content()
            .padding(20)
            .frame(maxWidth: 460)
            .campusGlass(radius: 28, shadow: true)
            .padding(.horizontal, 12)
    }
}

/// The calendar uses Shanghai time and defaults an unset time to 09:00.
struct CampusDateTimePicker: View {
    @Binding var value: Date?
    let withTime: Bool
    let title: String
    let onCancel: () -> Void
    let onSave: (Date) -> Void
    @State private var phase: Phase = .date

    private enum Phase {
        case date
        case time
    }

    private var selection: Binding<Date> {
        Binding(
            get: { value ?? Self.defaultDate },
            set: { value = $0 }
        )
    }

    var body: some View {
        CampusDetailSheet(title: title, closeTitle: "取消", onClose: onCancel,
                          confirmTitle: phase == .date && withTime ? "下一步" : "确定",
                          onConfirm: {
            if phase == .date && withTime { phase = .time }
            else { onSave(selection.wrappedValue) }
        }) {
            List {
                if phase == .date {
                    DatePicker(title, selection: selection, displayedComponents: [.date])
                        .datePickerStyle(.graphical)
                        .labelsHidden()
                } else {
                    DatePicker(title, selection: selection, displayedComponents: [.hourAndMinute])
                        .datePickerStyle(.wheel)
                        .labelsHidden()
                        .frame(maxWidth: .infinity)
                    Button("上一步") { phase = .date }
                }
            }
            .environment(\.calendar, Self.shanghaiCalendar)
        }
    }

    private static var shanghaiCalendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current
        return calendar
    }

    private static var defaultDate: Date {
        shanghaiCalendar.date(bySettingHour: 9, minute: 0, second: 0, of: Date()) ?? Date()
    }
}

/// Shared navigation and presentation for app-owned sheets, based on score details.
struct CampusDetailSheet<Content: View>: View {
    let title: String
    var closeTitle = "关闭"
    var onClose: (() -> Void)? = nil
    var closeDisabled = false
    var requiresCloseConfirmation = false
    var confirmTitle = "保存"
    var confirmDisabled = false
    var onConfirm: (() -> Void)? = nil
    @ViewBuilder let content: () -> Content
    @Environment(\.dismiss) private var dismiss

    private var closeButton: some View {
        Button(closeTitle) {
            if let onClose { onClose() }
            else { dismiss() }
        }.disabled(closeDisabled)
    }

    var body: some View {
        NavigationStack {
            content()
                .listStyle(.insetGrouped)
                .scrollContentBackground(.hidden)
                .hunauBackground()
                .toolbarBackground(.hidden, for: .navigationBar)
                .navigationTitle(title)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    if let onConfirm {
                        ToolbarItem(placement: .cancellationAction) { closeButton }
                        ToolbarItem(placement: .confirmationAction) {
                            Button(confirmTitle, action: onConfirm).disabled(confirmDisabled)
                        }
                    } else {
                        ToolbarItem(placement: .navigationBarTrailing) { closeButton }
                    }
                }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .interactiveDismissDisabled(closeDisabled || requiresCloseConfirmation)
    }
}

struct CampusLoadingView: View {
    var message = "正在加载…"

    var body: some View {
        VStack(spacing: 12) {
            ProgressView().tint(HUNAUColors.primary)
            Text(message)
                .font(HUNAUTypography.bodyMedium)
                .foregroundStyle(HUNAUColors.onSurfaceVariant)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .hunauBackground()
    }
}

struct CampusFeedback: Identifiable {
    enum Kind { case success, failure, pending }
    let id = UUID()
    let message: String
    let kind: Kind
    var duration: Double { kind == .success ? 3 : 4.5 }

    init(_ message: String, _ kind: Kind = .success) {
        self.message = message
        self.kind = kind
    }
}

struct CampusFeedbackBanner: View {
    let event: CampusFeedback
    @State private var remaining: CGFloat = 1
    private var color: Color {
        switch event.kind {
        case .success: return HUNAUColors.success
        case .failure: return HUNAUColors.failure
        case .pending: return HUNAUColors.pending
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Text(event.kind == .success ? "✓" : event.kind == .failure ? "!" : "…")
                    .font(HUNAUTypography.titleMedium)
                Text(event.message).font(HUNAUTypography.bodyLarge)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .foregroundStyle(color)
            .padding(16)
            Capsule().fill(color.opacity(0.22))
                .overlay(alignment: .leading) {
                    Capsule().fill(color).scaleEffect(x: remaining, y: 1, anchor: .leading)
                }
                .frame(height: 3).padding(.horizontal, 12).padding(.bottom, 5)
        }
        .background(.white.opacity(0.97), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .shadow(color: .black.opacity(0.12), radius: 5, y: 2)
        .accessibilityElement(children: .combine)
        .onAppear { withAnimation(.linear(duration: event.duration)) { remaining = 0 } }
    }
}

extension View {
    func campusFeedback(_ current: Binding<CampusFeedback?>, alignment: Alignment = .bottom) -> some View {
        overlay(alignment: alignment) {
            if let event = current.wrappedValue {
                // 相同文案也按独立事件重新计时，旧任务不得清除新提示。
                CampusFeedbackBanner(event: event)
                    .frame(maxWidth: 460).padding(16).allowsHitTesting(false)
                    .task(id: event.id) {
                        try? await Task.sleep(for: .seconds(event.duration))
                        guard !Task.isCancelled, current.wrappedValue?.id == event.id else { return }
                        current.wrappedValue = nil
                    }
                    .id(event.id)
            }
        }
    }
}

extension Color {
    init(hex: UInt32) {
        self.init(
            red: Double((hex >> 16) & 0xFF) / 255,
            green: Double((hex >> 8) & 0xFF) / 255,
            blue: Double(hex & 0xFF) / 255
        )
    }

}
