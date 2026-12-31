import SwiftUI
import UIKit

struct CampusDock: View {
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
                                Text(item.shortTitle)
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
