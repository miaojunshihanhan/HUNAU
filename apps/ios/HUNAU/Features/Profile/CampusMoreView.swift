import SwiftUI
import UIKit

struct CampusMoreView: View {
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
                environment.localStore.setSetting("dock_order", value: values.map(\.rawValue).joined(separator: ","))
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
