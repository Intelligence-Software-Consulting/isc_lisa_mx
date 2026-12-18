import SwiftUI

struct RootView: View {
    @AppStorage(SettingsKey.onboardingDone) private var onboardingDone = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var showWelcome = true

    var body: some View {
        ZStack {
            Brand.black.ignoresSafeArea()
            if showWelcome {
                WelcomeSplash { withAnimation(.easeOut(duration: 0.3)) { showWelcome = false } }
                    .transition(.opacity)
            } else if onboardingDone {
                HomeView().transition(.opacity)
            } else {
                OnboardingView { withAnimation { onboardingDone = true } }.transition(.opacity)
            }
        }
    }
}

/// Bienvenida animada discreta. Sigue al launch screen estático (que carga al instante)
/// y nunca bloquea: dura menos de un segundo y se omite con Reduce Motion.
struct WelcomeSplash: View {
    var onFinish: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var appeared = false

    var body: some View {
        LisaLogo(height: 260)
            .scaleEffect(appeared || reduceMotion ? 1 : 0.94)
            .opacity(appeared || reduceMotion ? 1 : 0.85)
            .task {
                if reduceMotion { onFinish(); return }
                withAnimation(.easeOut(duration: 0.5)) { appeared = true }
                try? await Task.sleep(for: .milliseconds(750))
                onFinish()
            }
    }
}
