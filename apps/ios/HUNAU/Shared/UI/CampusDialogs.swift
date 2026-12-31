import SwiftUI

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
