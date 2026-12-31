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

extension Color {
    init(hex: UInt32) {
        self.init(
            red: Double((hex >> 16) & 0xFF) / 255,
            green: Double((hex >> 8) & 0xFF) / 255,
            blue: Double(hex & 0xFF) / 255
        )
    }

}
