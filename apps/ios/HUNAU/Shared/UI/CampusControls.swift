import SwiftUI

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
