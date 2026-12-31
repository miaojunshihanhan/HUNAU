import SwiftUI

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
