import SwiftUI
import LisaCore

@main
struct LisaMxApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @State private var contracts = ContractStore.loadOrCrashInDebug()
    @State private var auth: AuthManager
    @State private var contributions: ContributionStore
    @State private var vocabulary = VocabularyCatalogStore()
    @State private var tips = TipStore()

    init() {
        let auth = AuthManager()
        _auth = State(initialValue: auth)
        _contributions = State(initialValue: ContributionStore(auth: auth))
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(contracts)
                .environment(auth)
                .environment(contributions)
                .environment(vocabulary)
                .environment(tips)
                .onOpenURL { _ = AuthManager.handle(url: $0) }
                .task { if FeatureFlags.contribute { await auth.restore() } }
                .task { await vocabulary.refresh() }
                .task { if FeatureFlags.supportTips { tips.start() } }
                .preferredColorScheme(.dark)
                .tint(Brand.red)
        }
    }
}

/// Bloqueo de orientación por pantalla: todo en vertical salvo Reconocer.
final class AppDelegate: NSObject, UIApplicationDelegate {
    static var orientationMask: UIInterfaceOrientationMask = .portrait

    func application(_ application: UIApplication,
                     supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        Self.orientationMask
    }

    @MainActor
    static func lock(_ mask: UIInterfaceOrientationMask) {
        orientationMask = mask
        guard let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene else { return }
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in }
        scene.keyWindow?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
    }
}
