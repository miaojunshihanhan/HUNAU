import SwiftUI

struct AppRootView: View {
    @EnvironmentObject private var environment: HUNAUEnvironment

    var body: some View {
        Group {
            switch environment.launchState {
            case .loading:
                StartupLoadingView()
            case .failed:
                StartupFailureView(retry: retry)
            case .signedOut:
                CampusLoginView()
            case .signedIn:
                if let session = environment.session {
                    SignedInNavigationView(session: session, signOut: signOut).id(ObjectIdentifier(session))
                } else {
                    StartupFailureView(retry: retry)
                }
            }
        }
        .task {
            await environment.restoreSession()
        }
        .modifier(UpdatePresentation())
        .hunauBackground()
        .accessibilityIdentifier("app.root")
        .alert(item: $environment.presentedError) { error in
            Alert(
                title: Text("HUNAU"),
                message: Text(error.message),
                dismissButton: .default(Text("确定")) {
                    environment.dismissError()
                }
            )
        }
    }

    private func retry() {
        Task { await environment.retryRestoreSession() }
    }

    private func signOut() {
        Task { await environment.signOut() }
    }
}

private struct StartupLoadingView: View {
    var body: some View {
        CampusLoadingView(message: "正在恢复会话…")
            .overlay {
                Image(systemName: "building.columns.fill")
                    .font(.system(size: 42))
                    .foregroundStyle(HUNAUColors.primary)
                    .offset(y: -58)
            }
    }
}

private struct StartupFailureView: View {
    let retry: () -> Void

    var body: some View {
        PlaceholderView(
            title: "无法恢复会话",
            message: "请检查设备状态后重试",
            systemImage: "exclamationmark.triangle",
            actionTitle: "重试",
            action: retry
        )
    }
}

private struct SignedInNavigationView: View {
    let session: CampusSession
    let signOut: () -> Void

    var body: some View {
        CampusNavigationView(session: session, onSignOut: signOut)
    }
}

private struct PlaceholderView: View {
    let title: String
    let message: String
    let systemImage: String
    var actionTitle: String?
    var action: (() -> Void)?

    var body: some View {
        VStack(spacing: 14) {
            Image(systemName: systemImage)
                .font(.system(size: 42))
                .foregroundStyle(HUNAUColors.primary)
            Text(title)
                .font(HUNAUTypography.titleMedium)
            Text(message)
                .multilineTextAlignment(.center)
                .font(HUNAUTypography.bodyMedium)
                .foregroundStyle(HUNAUColors.onSurfaceVariant)
            if let actionTitle, let action {
                Button(actionTitle, action: action)
                    .font(HUNAUTypography.labelLarge)
                    .buttonStyle(CampusPressStyle(radius: 14))
                    .padding(.horizontal, 16)
                    .frame(minHeight: 48)
                    .foregroundStyle(.white)
                    .background(HUNAUColors.action, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .padding(.top, 6)
            }
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .hunauBackground()
    }
}
