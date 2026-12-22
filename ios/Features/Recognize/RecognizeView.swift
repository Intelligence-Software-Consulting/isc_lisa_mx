import SwiftUI
import AVFoundation
import LisaCore

struct RecognizeView: View {
    @Environment(ContractStore.self) private var contracts
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @AppStorage(SettingsKey.mirrorPreview) private var mirrorPreview = true
    @AppStorage(SettingsKey.showSilhouette) private var showSilhouette = true
    @AppStorage(SettingsKey.manualMode) private var manualMode = false
    @AppStorage(SettingsKey.haptics) private var haptics = true
    @AppStorage(SettingsKey.speech) private var speechEnabled = true
    @AppStorage(SettingsKey.showDiagnostics) private var showDiagnostics = false
    @AppStorage(SettingsKey.cameraPosition) private var cameraPositionRaw = CameraPosition.back.rawValue
    @AppStorage(SettingsKey.recognitionModel) private var recognitionModelRaw = RecognitionModelChoice.defaultChoice.rawValue
    @State private var model: RecognizeViewModel?
    @AppStorage(SettingsKey.askFeedback) private var askFeedback = true
    /// Frase terminada esperando que la persona marque ✓/✗.
    @State private var feedback: FeedbackDraft?
    /// Si no es `nil`, la pantalla funciona en modo «Practica una seña» con esta palabra.
    var practiceTarget: LabelSet.Label? = nil

    private var modelChoice: RecognitionModelChoice { RecognitionModelChoice(rawValue: recognitionModelRaw) ?? .defaultChoice }

    /// En práctica la persona signa sola, así que arranca con la cámara frontal sin tocar la preferencia general.
    @State private var practiceCameraRaw = CameraPosition.front.rawValue
    private var activeCameraRaw: String { practiceTarget == nil ? cameraPositionRaw : practiceCameraRaw }
    private var cameraPosition: CameraPosition { CameraPosition(rawValue: activeCameraRaw) ?? .back }
    private var previewMirrored: Bool { cameraPosition == .front && mirrorPreview }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if let model {
                content(model)
            }
        }
        .statusBarHidden()
        .persistentSystemOverlays(.hidden)
        // Se recrea al cambiar de cámara (trasera = intérprete, frontal = práctica).
        .task(id: activeCameraRaw + recognitionModelRaw) {
            // Decisión del 15-dic: horizontal (preferida) y vertical con aviso.
            // 17-dic: el v46 solo en horizontal (sin normalizar, en vertical sus números no se parecen al entrenamiento).
            let portraitOK = contracts.framing.orientation.allowPortrait && !modelChoice.requiresLandscape
            AppDelegate.lock(portraitOK ? .allButUpsideDown : .landscape)
            model?.stop()
            let backend = RecognitionBackend.make(contracts: contracts, choice: modelChoice)
            let m = RecognizeViewModel(contracts: contracts, backend: backend, manualMode: manualMode, camera: cameraPosition,
                                       practiceTarget: practiceTarget)
            m.hapticsEnabled = haptics
            model = m
            UIApplication.shared.isIdleTimerDisabled = true
            await m.start(mirrorPreview: previewMirrored)
        }
        .onDisappear {
            model?.stop()
            UIApplication.shared.isIdleTimerDisabled = false
            AppDelegate.lock(.portrait)
        }
        .sheet(isPresented: Binding(get: { feedback != nil }, set: { if !$0 { feedback = nil } })) {
            if let d = feedback {
                FeedbackSheet(draft: d, modelId: modelChoice.bundledModelId() ?? modelChoice.rawValue) { feedback = nil }
                    .presentationDetents([.medium, .large])
            }
        }
        .onChange(of: mirrorPreview) { _, _ in model?.setMirrorPreview(previewMirrored) }
        .onChange(of: manualMode) { _, v in model?.setManualMode(v) }
    }

    @ViewBuilder
    private func content(_ m: RecognizeViewModel) -> some View {
        GeometryReader { geo in
            // La vista previa ocupa TODA la pantalla (ignora el área segura), así que la silueta se
            // calcula sobre ese mismo rectángulo. Antes se usaba solo el área segura y en horizontal
            // la silueta quedaba corrida hacia la muesca (más chica y a la izquierda de la imagen real).
            let insets = geo.safeAreaInsets
            let full = CGSize(width: geo.size.width + insets.leading + insets.trailing,
                              height: geo.size.height + insets.top + insets.bottom)
            let landscape = full.width > full.height
            let imageRect = AVMakeRect(aspectRatio: landscape ? CGSize(width: 16, height: 9) : CGSize(width: 9, height: 16),
                                       insideRect: CGRect(origin: .zero, size: full))
            ZStack {
                CameraPreview(layer: m.camera.previewLayer)
                    .ignoresSafeArea()
                    .accessibilityLabel(cameraPosition == .back ? "Vista de la cámara trasera" : "Vista de la cámara frontal")

                if showSilhouette && !manualMode && (landscape || contracts.framing.orientation.allowPortrait) {
                    SilhouetteOverlay(style: SilhouetteStyle(m.framing), mirrored: previewMirrored,
                                      geometry: landscape
                                        ? .landscape(contracts.model.camera.framingReference)
                                        : .portrait(contracts.framing.portrait.geometry))
                        .frame(width: imageRect.width, height: imageRect.height)
                        .position(x: imageRect.midX, y: imageRect.midY)
                }

                if case .error(let f) = m.phase {
                    ErrorPanel(failure: f) {
                        if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                    } close: { dismiss() }
                } else {
                    overlays(m, portrait: !landscape)
                }
            }
            .ignoresSafeArea()
        }
    }

    @ViewBuilder
    private func overlays(_ m: RecognizeViewModel, portrait: Bool) -> some View {
        VStack(spacing: 12) {
            HStack(alignment: .top) {
                RoundIconButton(systemName: "xmark", label: "Cerrar") { dismiss() }
                Spacer()
                if !portrait { StatusBanner(text: m.message, style: bannerStyle(m)); Spacer() }
                VStack(spacing: 10) {
                    RoundIconButton(systemName: isPaused(m) ? "play.fill" : "pause.fill",
                                    label: isPaused(m) ? "Reanudar cámara" : "Pausar cámara") { m.togglePause() }
                    RoundIconButton(systemName: "arrow.triangle.2.circlepath.camera",
                                    label: cameraPosition == .back ? "Cambiar a cámara frontal para practicar" : "Cambiar a cámara trasera, modo intérprete") {
                        let next = (cameraPosition == .back ? CameraPosition.front : .back).rawValue
                        if practiceTarget == nil { cameraPositionRaw = next } else { practiceCameraRaw = next }
                    }
                }
            }
            if portrait {
                // En vertical no cabe el mensaje entre los botones: va en su propia fila.
                StatusBanner(text: m.message, style: bannerStyle(m))
                if practiceTarget == nil { PortraitWarning(text: contracts.framing.orientation.portraitWarningEs) }
            }
            Spacer()
            if showDiagnostics {
                Text(verbatim: String(format: "%.0f FPS · %.1f ms · %@", m.diagnostics.fps, m.diagnostics.lastLatencyMs, m.diagnostics.lastTop))
                    .font(.caption.monospaced())
                    .padding(6)
                    .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 6))
                    .accessibilityLabel("Diagnóstico: \(Int(m.diagnostics.fps)) cuadros por segundo")
            }
            if m.practiceTarget != nil {
                PracticePanel(model: m)
            } else {
                // 22-dic: las candidatas en vivo mostraban palabras «previas» mientras la seña aún no terminaba.
                // Ahora solo se ven con el diagnóstico activado (Configuración).
                if showDiagnostics && !m.candidates.isEmpty { CandidatesRow(candidates: m.candidates) }
                ResultPanel(model: m, speechEnabled: speechEnabled) {
                    let d = m.finishPhrase()
                    if askFeedback { feedback = d }
                }
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 14)
        .safeAreaPadding(.all)
    }

    private func isPaused(_ m: RecognizeViewModel) -> Bool {
        if case .paused = m.phase { return true }; return false
    }

    private func bannerStyle(_ m: RecognizeViewModel) -> StatusBanner.Style {
        switch m.phase {
        case .ready where !manualMode, .capture: return .ready
        case .result: return .ready
        case .uncertain, .error: return .warning
        default:
            if case .stabilizing = m.framing { return .progress }
            return .guidance
        }
    }
}

// MARK: - Componentes

/// Aviso permanente en vertical: el modelo se entrenó en horizontal 16:9.
private struct PortraitWarning: View {
    let text: String
    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "rectangle.landscape.rotate").accessibilityHidden(true)
            Text(text).fixedSize(horizontal: false, vertical: true)
        }
        .font(.footnote.weight(.semibold))
        .foregroundStyle(.white)
        .padding(.horizontal, 14).padding(.vertical, 8)
        .background(.black.opacity(0.65), in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(Brand.red, lineWidth: 1.5))
        .accessibilityElement(children: .combine)
    }
}

private struct RoundIconButton: View {
    let systemName: String
    let label: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.title3.weight(.semibold))
                .foregroundStyle(.white)
                .frame(width: 52, height: 52)
                .background(.black.opacity(0.55), in: Circle())
                .overlay(Circle().stroke(.white.opacity(0.2)))
        }
        .accessibilityLabel(label)
    }
}

/// Mensaje de una sola línea. El estado se comunica con icono + texto, no solo con color.
struct StatusBanner: View {
    enum Style { case guidance, progress, ready, warning }
    let text: String
    let style: Style

    private var icon: String {
        switch style {
        case .guidance: return "figure.stand"
        case .progress: return "hourglass"
        case .ready: return "checkmark.circle.fill"
        case .warning: return "exclamationmark.triangle.fill"
        }
    }

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: icon).accessibilityHidden(true)
            Text(text).lineLimit(1).minimumScaleFactor(0.7)
        }
        .font(.title3.weight(.semibold))
        .foregroundStyle(style == .ready ? Brand.white : .white)
        .padding(.horizontal, 18)
        .frame(minHeight: 52)
        .background(style == .ready ? Brand.goStrong : Color.black.opacity(0.65), in: Capsule())
        .overlay(Capsule().stroke(.white.opacity(style == .ready ? 0 : 0.2)))
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.updatesFrequently)
    }
}

private struct ResultPanel: View {
    let model: RecognizeViewModel
    let speechEnabled: Bool
    /// Terminar la frase (y, si aplica, calificarla).
    let finish: () -> Void

    var body: some View {
        VStack(spacing: 10) {
            if case .capture(let p) = model.phase {
                ProgressView(value: p)
                    .tint(Brand.red)
                    .frame(maxWidth: 280)
                    .accessibilityLabel("Capturando seña")
            }
            HStack(spacing: 10) {
                if model.isSimulated {
                    Text("SIMULACIÓN")
                        .font(.caption.weight(.bold))
                        .padding(.horizontal, 8).padding(.vertical, 4)
                        .overlay(RoundedRectangle(cornerRadius: 6).stroke(Brand.red, lineWidth: 1.5))
                        .foregroundStyle(Brand.red)
                        .accessibilityLabel("Resultados simulados de demostración")
                }
                ForEach(Array(model.tokens.enumerated()), id: \.offset) { _, t in
                    Text(t)
                        .font(.headline)
                        .padding(.horizontal, 12).padding(.vertical, 6)
                        .background(.white.opacity(0.14), in: Capsule())
                }
                Spacer(minLength: 0)
                if model.lastResult != nil {
                    if FeatureFlags.speech && speechEnabled {
                        Button { model.speakLastResult() } label: { Label("Escuchar", systemImage: "speaker.wave.2.fill") }
                            .buttonStyle(.borderedProminent).tint(.white).foregroundStyle(.black)
                    }
                    Button(action: finish) { Label("Nueva frase", systemImage: "arrow.counterclockwise") }
                        .buttonStyle(.bordered).tint(.white)
                        .accessibilityHint("Termina la frase. Podrás marcar qué palabras acertó LISA.")
                }
            }
            .padding(12)
            .background(.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
    }
}

/// Las 3 palabras más probables en este momento, con su probabilidad.
/// Ayuda a entender qué «ve» el modelo aunque todavía no esté seguro.
private struct CandidatesRow: View {
    let candidates: [RecognizeViewModel.CandidateItem]
    var body: some View {
        HStack(spacing: 8) {
            Text("Quizá").font(.caption.weight(.semibold)).foregroundStyle(Brand.muted)
            ForEach(candidates) { c in
                HStack(spacing: 4) {
                    Text(c.label).font(.subheadline.weight(.semibold))
                    Text("\(Int((c.probability * 100).rounded())) %").font(.caption.monospacedDigit()).foregroundStyle(Brand.muted)
                }
                .padding(.horizontal, 10).padding(.vertical, 5)
                .background(.black.opacity(0.55), in: Capsule())
                .overlay(Capsule().stroke(.white.opacity(0.18)))
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Posibles señas: " + candidates.map(\.label).joined(separator: ", "))
    }
}

/// Modo práctica: palabra objetivo, avance del intento, resultado y marcador.
private struct PracticePanel: View {
    let model: RecognizeViewModel

    private var outcome: (icon: String, text: String, color: Color)? {
        switch model.practiceOutcome {
        case .perfect: return ("checkmark.seal.fill", "¡Muy bien!", Brand.goStrong)
        case .close(let rank, _): return ("hand.thumbsup.fill", "¡Casi! Quedó en el lugar \(rank)", Brand.goStrong.opacity(0.75))
        case .tryAgain: return ("arrow.counterclockwise", "Intenta de nuevo", Brand.red)
        case .pending: return nil
        }
    }

    var body: some View {
        VStack(spacing: 10) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Practica").font(.caption.weight(.semibold)).foregroundStyle(Brand.muted)
                    Text(model.practiceTarget?.displayName ?? "").font(.title2.bold())
                }
                Spacer(minLength: 8)
                if let o = outcome {
                    Label(o.text, systemImage: o.icon)
                        .font(.headline)
                        .padding(.horizontal, 14).padding(.vertical, 8)
                        .background(o.color, in: Capsule())
                        .transition(.scale.combined(with: .opacity))
                } else if model.practiceProgress > 0 {
                    ProgressView(value: model.practiceProgress).tint(Brand.red).frame(width: 120)
                        .accessibilityLabel("Intento en curso")
                }
                let s = model.practiceStats
                if s.attempts > 0 {
                    Text("\(s.perfect + s.close)/\(s.attempts)")
                        .font(.headline.monospacedDigit())
                        .padding(.horizontal, 10).padding(.vertical, 6)
                        .background(.white.opacity(0.14), in: Capsule())
                        .accessibilityLabel("\(s.perfect + s.close) aciertos de \(s.attempts) intentos")
                }
            }
            if model.isSimulated {
                Text("SIMULACIÓN").font(.caption.weight(.bold)).foregroundStyle(Brand.red)
            }
        }
        .padding(14)
        .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .animation(.easeOut(duration: 0.2), value: model.practiceOutcome)
    }
}

private struct ErrorPanel: View {
    let failure: RecognitionFailure
    let openSettings: () -> Void
    let close: () -> Void

    var body: some View {
        VStack(spacing: 18) {
            Image(systemName: failure == .cameraDenied ? "video.slash" : "exclamationmark.triangle")
                .font(.system(size: 44)).accessibilityHidden(true)
            Text(RecognizeViewModel.text(for: failure)).font(.title3.bold()).multilineTextAlignment(.center)
            if failure == .cameraDenied {
                Text("LISA Mx solo usa la cámara en tu dispositivo y no graba video.")
                    .font(.body).foregroundStyle(Brand.muted).multilineTextAlignment(.center)
                Button("Abrir Configuración", action: openSettings).buttonStyle(PrimaryButtonStyle())
            }
            Button("Cerrar", action: close).buttonStyle(SecondaryButtonStyle())
        }
        .frame(maxWidth: 420)
        .padding(28)
        .background(.black.opacity(0.85), in: RoundedRectangle(cornerRadius: 24))
    }
}

/// Al terminar una frase: la persona marca cada palabra como acertada o no.
/// Opcional y anónimo: solo se envía la palabra, si acertó y la versión del modelo.
private struct FeedbackSheet: View {
    @State var draft: FeedbackDraft
    let modelId: String
    let done: () -> Void

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(draft.words) { w in
                        HStack {
                            Text(w.displayName).font(.title3.weight(.semibold))
                            Spacer()
                            markButton(w, .correct, icon: "checkmark.circle.fill", color: Brand.go, label: "Acertó")
                            markButton(w, .wrong, icon: "xmark.circle.fill", color: Brand.red, label: "No acertó")
                        }
                        .accessibilityElement(children: .contain)
                    }
                } footer: {
                    Text("Nos ayuda a saber qué palabras reconoce bien LISA y a premiar a quienes las enseñaron. Solo enviamos la palabra y si acertó; nunca imágenes ni datos tuyos.")
                }
            }
            .navigationTitle("¿LISA acertó?")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Ahora no", action: done) }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Enviar") {
                        if let f = draft.feedback(modelId: modelId, appVersion: AppConfig.appVersion) {
                            let client = FeedbackClient(baseURL: AppConfig.apiBaseURL)
                            Task.detached { try? await client.send(f) } // sin red, se pierde: no bloquea a nadie
                        }
                        done()
                    }
                    .disabled(draft.markedCount == 0)
                }
            }
        }
    }

    private func markButton(_ w: FeedbackDraft.Word, _ mark: FeedbackDraft.Mark, icon: String, color: Color, label: String) -> some View {
        Button { draft.mark(w.id, mark) } label: {
            Image(systemName: icon)
                .font(.title)
                .foregroundStyle(w.mark == mark ? color : Color.secondary.opacity(0.35))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(w.displayName): \(label)")
        .accessibilityAddTraits(w.mark == mark ? .isSelected : [])
    }
}
