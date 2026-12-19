import SwiftUI

@main
struct HUNAUApp: App {
    @StateObject private var environment: HUNAUEnvironment

    init() {
        _environment = StateObject(wrappedValue: HUNAUEnvironment())
    }

    var body: some Scene {
        WindowGroup {
            AppRootView()
                .environmentObject(environment)
                .hunauTheme()
        }
    }
}
