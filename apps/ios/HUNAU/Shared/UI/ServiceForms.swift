import Foundation
import Combine
import SwiftUI
import UniformTypeIdentifiers


@MainActor final class ServiceAction: ObservableObject {
    @Published private(set) var busy = false
    @Published var message = ""
    @Published var failure = ""

    func run(_ operation: @escaping @MainActor () async throws -> Void) {
        guard !busy else { return }
        busy = true
        failure = ""
        message = ""
        Task {
            defer { busy = false }
            do { try await operation() }
            catch is CancellationError {}
            catch { failure = error.localizedDescription }
        }
    }
}

struct ServiceFeedback: View {
    @ObservedObject var action: ServiceAction
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if action.busy { ProgressView().frame(maxWidth: .infinity) }
            if !action.message.isEmpty { Text(action.message).foregroundStyle(HUNAUColors.primary) }

        }
    }
}

extension View {
    // 在页面或弹窗根节点监听，列表项滚出屏幕后仍能收到错误提示。
    func serviceFailure(_ failure: String) -> some View {
        modifier(ServiceFailureBanner(failure: failure))
    }
}

private struct ServiceFailureBanner: ViewModifier {
    let failure: String
    @State private var feedback: CampusFeedback?
    func body(content: Content) -> some View {
        content.onChange(of: failure) { value in
            if !value.isEmpty { feedback = CampusFeedback(value,.failure) }
        }.campusFeedback($feedback)
    }
}

struct ServiceSection<Content: View>: View {
    let title: String
    @ViewBuilder let content: () -> Content
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if !title.isEmpty { Text(title).font(HUNAUTypography.titleMedium) }
            content()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16).campusGlass()
    }
}

struct ServiceDateButton: View {
    let title: String
    let raw: String
    var time = true
    let save: (Date) -> Void
    @State private var date: Date?
    @State private var showing = false
    var body: some View {
        Button {
            date = SchoolDate.parse(raw)
            showing = true
        } label: {
            LabeledContent(title, value: raw.or("请选择")).frame(minHeight: 44)
        }
        .sheet(isPresented: $showing) {
            CampusDateTimePicker(value: $date, withTime: time, title: title, onCancel: { showing = false }) {
                showing = false
                save($0)
            }
            .environment(\.timeZone, SchoolDate.calendar.timeZone)
        }
    }
}
