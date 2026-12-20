import SwiftUI
import LisaCore

struct HomeView: View {
    @State private var showRecognizer = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 28) {
                    LisaLogo(height: 200).padding(.top, 8)

                    VStack(spacing: 8) {
                        Text("Reconocimiento de vocabulario LSM")
                            .font(.title2.bold())
                            .multilineTextAlignment(.center)
                        Text("Señas aisladas · procesado en tu dispositivo")
                            .font(.subheadline).foregroundStyle(Brand.muted)
                    }

                    Button {
                        showRecognizer = true
                    } label: {
                        Label("Comenzar a reconocer", systemImage: "camera.viewfinder")
                    }
                    .buttonStyle(PrimaryButtonStyle())
                    .accessibilityHint("Abre la cámara con la guía de encuadre")

                    NavigationLink {
                        PracticeView()
                    } label: {
                        Label("Practica una seña", systemImage: "hand.raised")
                    }
                    .buttonStyle(SecondaryButtonStyle())
                    .accessibilityHint("Elige una palabra, sígnala y LISA te dice si la reconoció")

                    if FeatureFlags.contribute {
                        NavigationLink {
                            ContributeView()
                        } label: {
                            Label("Contribuir con mis señas", systemImage: "hands.and.sparkles")
                        }
                        .buttonStyle(SecondaryButtonStyle())
                        .accessibilityHint("Graba tomas del vocabulario para que LISA entienda a más personas")
                    }

                    VStack(spacing: 0) {
                        NavRow(title: "Vocabulario", icon: "text.book.closed") { VocabularyView() }
                        NavRow(title: "Acerca de", icon: "info.circle") { AboutView() }
                        NavRow(title: "Privacidad", icon: "lock.shield") { PrivacyView() }
                        if FeatureFlags.supportTips {
                            NavRow(title: "Apoya el desarrollo", icon: "heart") { SupportView() }
                        }
                        NavRow(title: "Configuración", icon: "gearshape", isLast: true) { SettingsView() }
                    }
                    .background(Brand.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                }
                .padding(.horizontal, 24)
                .padding(.bottom, 32)
            }
            .background(Brand.black.ignoresSafeArea())
            .toolbar(.hidden, for: .navigationBar)
        }
        .fullScreenCover(isPresented: $showRecognizer) {
            RecognizeView()
        }
    }
}

private struct NavRow<Destination: View>: View {
    let title: String
    let icon: String
    var isLast = false
    @ViewBuilder var destination: () -> Destination

    var body: some View {
        NavigationLink {
            destination()
        } label: {
            HStack(spacing: 14) {
                Image(systemName: icon).frame(width: 26).foregroundStyle(Brand.white).accessibilityHidden(true)
                Text(title).font(.body).foregroundStyle(Brand.white)
                Spacer()
                Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(Brand.muted)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, 18)
            .frame(minHeight: 56)
            .contentShape(Rectangle())
        }
        .overlay(alignment: .bottom) {
            if !isLast { Divider().background(Brand.stroke).padding(.leading, 58) }
        }
    }
}
