import SwiftUI
import AVFoundation

/// Primera apertura sin cuenta: propósito y alcance, privacidad, permiso de cámara
/// en contexto y un tutorial breve opcional.
struct OnboardingView: View {
    var onFinish: () -> Void
    @State private var page = 0
    private let lastPage = 3

    var body: some View {
        VStack(spacing: 0) {
            TabView(selection: $page) {
                PurposePage().tag(0)
                PrivacyPage().tag(1)
                CameraPermissionPage(onContinue: { advance() }).tag(2)
                TutorialPage().tag(3)
            }
            .tabViewStyle(.page(indexDisplayMode: .always))
            .indexViewStyle(.page(backgroundDisplayMode: .always))

            HStack(spacing: 12) {
                if page == lastPage {
                    Button("Empezar", action: onFinish).buttonStyle(PrimaryButtonStyle())
                } else if page != 2 {
                    Button("Continuar") { advance() }.buttonStyle(PrimaryButtonStyle())
                }
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 12)
            .frame(minHeight: 80)
        }
        .background(Brand.black.ignoresSafeArea())
        .overlay(alignment: .topTrailing) {
            if page == lastPage || page == 1 {
                Button("Omitir") { page == lastPage ? onFinish() : withAnimation { page = 2 } }
                    .font(.body.weight(.semibold))
                    .foregroundStyle(Brand.muted)
                    .padding()
                    .accessibilityHint(page == lastPage ? "Omite el tutorial" : "Va al permiso de cámara")
            }
        }
    }

    private func advance() { withAnimation { page = min(page + 1, lastPage) } }
}

private struct OnboardingPage<Content: View>: View {
    let systemImage: String?
    let title: String
    @ViewBuilder var content: Content

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                if let systemImage {
                    Image(systemName: systemImage)
                        .font(.system(size: 44, weight: .light))
                        .foregroundStyle(Brand.white)
                        .accessibilityHidden(true)
                        .padding(.top, 48)
                }
                Text(title)
                    .font(.largeTitle.bold())
                    .foregroundStyle(Brand.white)
                    .accessibilityAddTraits(.isHeader)
                content
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 28)
            .padding(.bottom, 60)
        }
    }
}

private struct Bullet: View {
    let icon: String
    let text: String
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 14) {
            Image(systemName: icon).foregroundStyle(Brand.red).frame(width: 24).accessibilityHidden(true)
            Text(text).font(.body).foregroundStyle(Brand.white.opacity(0.9))
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
    }
}

private struct PurposePage: View {
    var body: some View {
        ScrollView {
            VStack(spacing: 24) {
                LisaLogo(height: 220).padding(.top, 24)
                Text("Reconocimiento de vocabulario LSM")
                    .font(.title.bold())
                    .multilineTextAlignment(.center)
                    .accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 14) {
                    Bullet(icon: "hand.raised", text: "Apunta la cámara de tu dispositivo a una persona que signa y LISA Mx muestra en pantalla las señas aisladas de Lengua de Señas Mexicana que reconoce.")
                    Bullet(icon: "text.book.closed", text: "Su vocabulario nació de una investigación doctoral y crece con las palabras que propone la comunidad.")
                    Bullet(icon: "exclamationmark.bubble", text: "No traduce conversaciones ni frases, y no sustituye a una persona intérprete ni la atención médica.")
                }
            }
            .padding(.horizontal, 28)
            .padding(.bottom, 60)
        }
    }
}

private struct PrivacyPage: View {
    var body: some View {
        OnboardingPage(systemImage: "lock.shield", title: "Tu privacidad") {
            VStack(alignment: .leading, spacing: 14) {
                Bullet(icon: "iphone", text: "La cámara se procesa en tu dispositivo.")
                Bullet(icon: "video.slash", text: "Al reconocer no grabamos ni guardamos video.")
                Bullet(icon: "person.crop.circle.badge.xmark", text: "No necesitas cuenta ni datos personales.")
                Bullet(icon: "icloud.slash", text: "Nada sale de tu teléfono para reconocer una seña.")
            }
        }
    }
}

private struct CameraPermissionPage: View {
    var onContinue: () -> Void
    @State private var status = AVCaptureDevice.authorizationStatus(for: .video)
    @Environment(\.openURL) private var openURL

    var body: some View {
        OnboardingPage(systemImage: "camera", title: "Permiso de cámara") {
            Text("LISA Mx usa la cámara trasera para ver las manos, el rostro y los hombros de la persona que signa. También puedes usar la frontal para practicar. Puedes pausarla cuando quieras.")
                .font(.body).foregroundStyle(Brand.white.opacity(0.9))
                .fixedSize(horizontal: false, vertical: true)

            VStack(spacing: 12) {
                switch status {
                case .authorized:
                    Label("Cámara permitida", systemImage: "checkmark.circle.fill")
                        .font(.headline).foregroundStyle(Brand.white)
                        .frame(maxWidth: .infinity, minHeight: 44)
                    Button("Continuar", action: onContinue).buttonStyle(PrimaryButtonStyle())
                case .denied, .restricted:
                    Text("El acceso a la cámara está desactivado. Actívalo en Configuración para poder reconocer señas.")
                        .font(.callout).foregroundStyle(Brand.muted)
                    Button("Abrir Configuración") {
                        if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                    }.buttonStyle(PrimaryButtonStyle())
                    Button("Continuar sin cámara", action: onContinue).buttonStyle(SecondaryButtonStyle())
                default:
                    Button("Permitir cámara") {
                        Task {
                            _ = await AVCaptureDevice.requestAccess(for: .video)
                            status = AVCaptureDevice.authorizationStatus(for: .video)
                        }
                    }.buttonStyle(PrimaryButtonStyle())
                    Button("Ahora no", action: onContinue).buttonStyle(SecondaryButtonStyle())
                }
            }
            .padding(.top, 8)
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in
            status = AVCaptureDevice.authorizationStatus(for: .video)
        }
    }
}

private struct TutorialPage: View {
    var body: some View {
        OnboardingPage(systemImage: "figure.stand", title: "Cómo encuadrar") {
            VStack(alignment: .leading, spacing: 14) {
                Bullet(icon: "person.wave.2", text: "Pide permiso a la persona que signa y apunta la cámara trasera hacia ella.")
                Bullet(icon: "rectangle.landscape.rotate", text: "Sostén el dispositivo estable. En horizontal reconoce mejor; en vertical también funciona, con menor precisión.")
                Bullet(icon: "person.crop.rectangle", text: "Encuadra su cabeza, hombros y torso, como en la silueta, con espacio a los lados para las manos.")
                Bullet(icon: "sun.max", text: "Busca buena luz sobre la persona, no a sus espaldas.")
                Bullet(icon: "checkmark.seal", text: "Cuando veas «Listo para signar», la persona puede signar y verás la palabra en pantalla.")
            }
            Text("La silueta es una guía, no un molde: si la persona usa silla de ruedas o su cuerpo no coincide, puedes ocultarla o usar el modo manual en Configuración.")
                .font(.footnote).foregroundStyle(Brand.muted)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}
