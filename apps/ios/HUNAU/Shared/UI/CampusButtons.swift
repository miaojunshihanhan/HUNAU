import SwiftUI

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
