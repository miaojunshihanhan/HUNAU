import SwiftUI
import BackgroundTasks

@main
struct HUNAUApp: App {
    @Environment(\.scenePhase) private var phase
    @StateObject private var environment: HUNAUEnvironment

    init() {
        _environment = StateObject(wrappedValue: HUNAUEnvironment())
    }

    var body: some Scene {
        WindowGroup {
            AppRootView()
                .environmentObject(environment)
                .environmentObject(environment.study)
                .hunauTheme()
                .preferredColorScheme(.light)
                .onOpenURL { environment.study.open($0) }
                .onChange(of: phase) { newPhase in
                    if newPhase == .active && environment.session != nil {
                        Task { await environment.study.refresh(force: false) }
                    }
                }
        }
        .backgroundTask(.appRefresh(StudyCenter.refreshID)) {
            await environment.restoreSession()
            await environment.study.background()
        }
    }
}
