import SwiftUI
import LisaCore

struct InfoPage<Content: View>: View {
    let title: String
    @ViewBuilder var content: Content
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) { content }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(24)
        }
        .background(Brand.black.ignoresSafeArea())
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.large)
    }
}

struct Paragraph: View {
    let text: LocalizedStringKey
    init(_ text: LocalizedStringKey) { self.text = text }
    var body: some View {
        Text(text).font(.body).foregroundStyle(Brand.white.opacity(0.9)).fixedSize(horizontal: false, vertical: true)
    }
}

struct AboutView: View {
    @Environment(ContractStore.self) private var contracts
    var body: some View {
        InfoPage(title: "Acerca de") {
            LisaLogo(height: 140).frame(maxWidth: .infinity)
            Paragraph("LISA Mx es un producto de **Intelligence Software Consulting (ISC)**. Reconoce vocabulario aislado de Lengua de Señas Mexicana a partir de puntos del cuerpo y las manos.")
            Paragraph("Nació de la investigación doctoral MSL-150, con modelos recurrentes publicados en [Sensors 2026, 26(1), 27](https://doi.org/10.3390/s26010027). Datos: [Zenodo 10.5281/zenodo.17783312](https://doi.org/10.5281/zenodo.17783312). Hoy su vocabulario crece con las palabras que propone la comunidad.")
            Paragraph("Las métricas de laboratorio no garantizan el mismo desempeño con otras personas, luz o teléfonos.")
            VStack(alignment: .leading, spacing: 6) {
                Text("Modelo").font(.headline)
                Text(contracts.model.model.id).font(.callout.monospaced())
                Text(verbatim: "SHA-256 " + String(contracts.model.model.sha256.prefix(12)) + "…").font(.caption.monospaced()).foregroundStyle(Brand.muted)
                Text("Contrato \(contracts.model.contractVersion)").font(.caption).foregroundStyle(Brand.muted)
                let status = RecognitionBackend.status()
                Text(status.detail)
                    .font(.callout.weight(.semibold)).foregroundStyle(status.isReal ? Brand.white : Brand.red)
                    .padding(.top, 6)
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Brand.surface, in: RoundedRectangle(cornerRadius: 14))
        }
    }
}

struct PrivacyView: View {
    var body: some View {
        InfoPage(title: "Privacidad") {
            Paragraph("**Procesamiento local.** Al reconocer y practicar, la cámara se analiza en tu dispositivo con MediaPipe y el modelo LSTM. No se envían imágenes ni puntos del cuerpo a ningún servidor.")
            Paragraph("**Respeto a la persona que signa.** En modo intérprete apuntas la cámara a otra persona: pídele permiso antes de usarla.")
            Paragraph("**Sin grabación al reconocer.** Reconocer y Practicar no graban, no guardan video y no conservan fotos.")
            Paragraph("**Sin cuenta para reconocer.** Solo pedimos cuenta y datos si decides contribuir con tus señas.")
            Paragraph("**Retención cero.** Las palabras reconocidas solo viven en pantalla mientras usas la cámara.")
            Paragraph("**Calificar es opcional.** Si marcas ✓ o ✗ al terminar una frase, se envía cada palabra, si acertó y las versiones de la app y del modelo, sin tu nombre, tu cuenta ni imágenes. Puedes desactivarlo en Configuración.")
            Paragraph("**Contribuir es opcional.** Solo en «Contribuir con mis señas», con tu cuenta y tu consentimiento expreso, la app procesa tus tomas dentro del teléfono y guarda únicamente los puntos de cuerpo y manos. **Nunca se guarda ni se envía video ni fotos.** Revisas la figura de puntos antes de enviarla; viaja cifrada, con tu código de contribuyente y no con tu nombre, a un almacenamiento privado en México, y se borra del teléfono al confirmarse. Puedes borrar tus tomas o eliminar tu cuenta desde «Mi contribución».")
            Paragraph("**Apoyos.** Si dejas un apoyo económico, Apple hace el cobro. ISC no recibe tu nombre, tu correo ni los datos de tu tarjeta.")
            Link("Aviso de privacidad completo", destination: AppConfig.legal("privacidad"))
                .font(.body.weight(.semibold))
                .foregroundStyle(Brand.white)
                .underline()
        }
    }
}

struct SettingsView: View {
    @AppStorage(SettingsKey.mirrorPreview) private var mirrorPreview = true
    @AppStorage(SettingsKey.showSilhouette) private var showSilhouette = true
    @AppStorage(SettingsKey.manualMode) private var manualMode = false
    @AppStorage(SettingsKey.haptics) private var haptics = true
    @AppStorage(SettingsKey.speech) private var speech = true
    @AppStorage(SettingsKey.onboardingDone) private var onboardingDone = true
    @AppStorage(SettingsKey.cameraPosition) private var cameraPosition = CameraPosition.back.rawValue
    @AppStorage(SettingsKey.showDiagnostics) private var showDiagnostics = false
    @AppStorage(SettingsKey.askFeedback) private var askFeedback = true
    @AppStorage(SettingsKey.recognitionModel) private var recognitionModel = RecognitionModelChoice.defaultChoice.rawValue
    @Environment(ContractStore.self) private var contracts

    private var modelChoice: RecognitionModelChoice { RecognitionModelChoice(rawValue: recognitionModel) ?? .defaultChoice }

    var body: some View {
        Form {
            Section {
                Picker("Modelo", selection: $recognitionModel) {
                    ForEach(RecognitionModelChoice.allCases) { Text($0.title).tag($0.rawValue) }
                }
            } header: { Text("Reconocimiento") } footer: {
                Text("El v2 (recomendado) se re-entrenó para tolerar mejor la distancia, la orientación y a personas distintas a la del entrenamiento. El v46 original solo funciona en horizontal.")
            }
            Section {
                Picker("Cámara", selection: $cameraPosition) {
                    Text("Trasera · intérprete").tag(CameraPosition.back.rawValue)
                    Text("Frontal · práctica").tag(CameraPosition.front.rawValue)
                }
                Toggle("Vista en espejo (frontal)", isOn: $mirrorPreview)
                    .disabled(cameraPosition == CameraPosition.back.rawValue)
                Toggle("Mostrar silueta guía", isOn: $showSilhouette)
                Toggle("Modo manual (sin guía de encuadre)", isOn: $manualMode)
            } header: { Text("Cámara") } footer: {
                Text("Con la trasera, apunta el dispositivo a la persona que signa; las instrucciones son para ti. La frontal sirve para practicar. El reconocimiento siempre usa la imagen sin espejo, como en el entrenamiento.")
            }
            Section("Respuesta") {
                Toggle("Vibración discreta", isOn: $haptics)
                Toggle("Calificar cada frase (✓/✗)", isOn: $askFeedback)
                if FeatureFlags.speech { Toggle("Botón Escuchar", isOn: $speech) }
            }
            Section("Acerca de esta versión") {
                LabeledContent("App", value: Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "–")
                LabeledContent("Modelo", value: modelChoice.bundledModelId() ?? (modelChoice == .v46 ? contracts.model.model.id : "msl150-v2normaug-ep20"))
                LabeledContent("Motor", value: RecognitionBackend.status(choice: modelChoice).detail)
                Toggle("Mostrar diagnóstico (FPS y latencia)", isOn: $showDiagnostics)
                NavigationLink("Prueba con un video") { ParityView() }
                Button("Ver de nuevo la introducción") { onboardingDone = false }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Brand.black.ignoresSafeArea())
        .navigationTitle("Configuración")
    }
}
