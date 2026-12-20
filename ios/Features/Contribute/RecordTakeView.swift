import AVFoundation
import SwiftUI
import LisaCore

/// Pantalla completa para grabar las tomas de una palabra.
struct RecordTakeView: View {
    let target: ContributionTarget
    @Environment(ContractStore.self) private var contracts
    @Environment(ContributionStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var model: RecordTakeViewModel?

    var body: some View {
        ZStack {
            Brand.black.ignoresSafeArea()
            if let model { content(model) }
        }
        .statusBarHidden()
        .task {
            if model == nil { model = RecordTakeViewModel(target: target, store: store, contracts: contracts) }
            AppDelegate.lock(.allButUpsideDown)
            await model?.startCamera()
        }
        .onDisappear {
            model?.stopCamera()
            AppDelegate.lock(.portrait)
        }
    }

    @ViewBuilder
    private func content(_ m: RecordTakeViewModel) -> some View {
        GeometryReader { geo in
            let insets = geo.safeAreaInsets
            let full = CGSize(width: geo.size.width + insets.leading + insets.trailing,
                              height: geo.size.height + insets.top + insets.bottom)
            let landscape = full.width > full.height
            let imageRect = AVMakeRect(aspectRatio: landscape ? CGSize(width: 16, height: 9) : CGSize(width: 9, height: 16),
                                       insideRect: CGRect(origin: .zero, size: full))
            ZStack {
                if let cam = m.camera {
                    CameraPreview(layer: cam.previewLayer)
                        .ignoresSafeArea()
                        .accessibilityLabel(m.position == .front ? "Vista de la cámara frontal" : "Vista de la cámara trasera")
                }
                if showsSilhouette(m) {
                    SilhouetteOverlay(style: SilhouetteStyle(m.framing), mirrored: m.position == .front,
                                      geometry: landscape
                                        ? .landscape(contracts.model.camera.framingReference)
                                        : .portrait(contracts.framing.portrait.geometry))
                        .frame(width: imageRect.width, height: imageRect.height)
                        .position(x: imageRect.midX, y: imageRect.midY)
                }
                overlay(m, landscape: landscape)
                    .padding(.horizontal, 20)
                    .padding(.top, max(insets.top, 12))
                    .padding(.bottom, max(insets.bottom, 16))
            }
            .ignoresSafeArea()
        }
    }

    private func showsSilhouette(_ m: RecordTakeViewModel) -> Bool {
        switch m.phase {
        case .framing, .countdown, .recording: return true
        default: return false
        }
    }

    @ViewBuilder
    private func overlay(_ m: RecordTakeViewModel, landscape: Bool) -> some View {
        VStack(spacing: 12) {
            topBar(m)
            Spacer(minLength: 0)
            switch m.phase {
            case .intro: IntroCard(m: m, landscape: landscape)
            case .framing: FramingPanel(m: m, landscape: landscape)
            case .countdown(let n): CountdownBadge(n: n) { m.cancelCountdown() }
            case .recording(let p): RecordingPanel(progress: p) { m.stopTakeManually() }
            case .checking, .sending: BusyCard(text: m.phase == .checking ? "Revisando la toma…" : "Enviando…")
            case .review: if let d = m.draft { ReviewPanel(draft: d, m: m) }
            case .problem(let message): ProblemCard(message: message) { m.beginFraming() }
            case .complete: CompleteCard(m: m) { dismiss() }
            case .error(let message): ProblemCard(message: message, button: "Cerrar") { dismiss() }
            }
        }
    }

    private func topBar(_ m: RecordTakeViewModel) -> some View {
        HStack(alignment: .top) {
            Button { dismiss() } label: {
                Image(systemName: "xmark").font(.headline).frame(width: 44, height: 44)
                    .background(.ultraThinMaterial, in: Circle())
            }
            .accessibilityLabel("Cerrar")
            Spacer()
            VStack(spacing: 4) {
                Text(m.target.title).font(.title3.bold())
                TakeDots(done: m.takesTotal, needed: m.minTakes)
            }
            .padding(.horizontal, 14).padding(.vertical, 8)
            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .accessibilityElement(children: .combine)
            Spacer()
            Button { Task { await m.switchCamera() } } label: {
                Image(systemName: "arrow.triangle.2.circlepath.camera").font(.headline).frame(width: 44, height: 44)
                    .background(.ultraThinMaterial, in: Circle())
            }
            .disabled(!(m.phase == .framing || m.phase == .intro))
            .accessibilityLabel(m.position == .front ? "Usar la cámara trasera (alguien más te graba)" : "Usar la cámara frontal")
        }
        .foregroundStyle(Brand.white)
    }
}

/// ●●○ tomas hechas de las necesarias.
struct TakeDots: View {
    let done: Int
    let needed: Int
    var body: some View {
        HStack(spacing: 5) {
            ForEach(0..<max(needed, done), id: \.self) { i in
                Circle().fill(i < done ? Brand.go : Brand.white.opacity(0.3)).frame(width: 9, height: 9)
            }
        }
        .accessibilityElement()
        .accessibilityLabel("\(min(done, needed)) de \(needed) tomas")
    }
}

private struct Card<Content: View>: View {
    @ViewBuilder var content: () -> Content
    var body: some View {
        VStack(spacing: 14, content: content)
            .padding(20)
            .frame(maxWidth: 520)
            .background(Brand.black.opacity(0.82), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).stroke(Brand.stroke))
            .foregroundStyle(Brand.white)
    }
}

private struct IntroCard: View {
    let m: RecordTakeViewModel
    let landscape: Bool
    var body: some View {
        Card {
            Text("Vas a grabar «\(m.target.title)»").font(.title3.bold()).multilineTextAlignment(.center)
            VStack(alignment: .leading, spacing: 8) {
                Label("Haz la seña como la haces todos los días.", systemImage: "hand.wave")
                Label("Graba \(m.minTakes) tomas. Entre una y otra baja las manos.", systemImage: "repeat")
                Label("Coloca el teléfono fijo, de preferencia horizontal.", systemImage: "rectangle.landscape.rotate")
                Label("Antes de enviar podrás ver cada toma.", systemImage: "eye")
            }
            .font(.subheadline)
            Button("Ya la conozco, empezar") { m.beginFraming() }.buttonStyle(PrimaryButtonStyle())
        }
    }
}

private struct FramingPanel: View {
    let m: RecordTakeViewModel
    let landscape: Bool
    var body: some View {
        VStack(spacing: 10) {
            if let notice = m.notice {
                Text(notice).font(.subheadline.weight(.semibold))
                    .padding(.horizontal, 14).padding(.vertical, 8)
                    .background(Brand.goStrong, in: Capsule())
                    .foregroundStyle(Brand.white)
                    .accessibilityAddTraits(.isStaticText)
            }
            Text(m.framing.isReady ? "Listo. Pulsa grabar y haz la seña al terminar la cuenta." : m.framingMessage)
                .font(.headline).multilineTextAlignment(.center)
                .padding(.horizontal, 16).padding(.vertical, 10)
                .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .foregroundStyle(Brand.white)
                .accessibilityAddTraits(.updatesFrequently)
            Button {
                m.startTake()
            } label: {
                Label("Grabar toma \(m.takesTotal + 1)", systemImage: "record.circle")
            }
            .buttonStyle(RecordButtonStyle(enabled: m.framing.isReady))
            .disabled(!m.framing.isReady)
            .frame(maxWidth: 420)
        }
    }
}

private struct RecordButtonStyle: ButtonStyle {
    let enabled: Bool
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .frame(maxWidth: .infinity, minHeight: 56)
            .foregroundStyle(Brand.white)
            .background(enabled ? Brand.red : Brand.white.opacity(0.18), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .opacity(configuration.isPressed ? 0.8 : 1)
    }
}

private struct CountdownBadge: View {
    let n: Int
    let cancel: () -> Void
    var body: some View {
        VStack(spacing: 16) {
            Text("\(n)").font(.system(size: 96, weight: .bold, design: .rounded)).monospacedDigit()
                .frame(width: 160, height: 160)
                .background(.ultraThinMaterial, in: Circle())
                .accessibilityLabel("Grabando en \(n)")
            Button("Cancelar", action: cancel).buttonStyle(SecondaryButtonStyle()).frame(maxWidth: 220)
        }
        .foregroundStyle(Brand.white)
        Spacer(minLength: 0)
    }
}

private struct RecordingPanel: View {
    let progress: Double
    let stop: () -> Void
    var body: some View {
        VStack(spacing: 12) {
            HStack(spacing: 8) {
                Circle().fill(Brand.red).frame(width: 12, height: 12)
                Text("Grabando: haz la seña y baja las manos al terminar").font(.headline)
            }
            .padding(.horizontal, 16).padding(.vertical, 10)
            .background(.ultraThinMaterial, in: Capsule())
            ProgressView(value: progress).tint(Brand.red).frame(maxWidth: 360)
                .accessibilityLabel("Tiempo de la toma")
            Button("Detener", action: stop).buttonStyle(SecondaryButtonStyle()).frame(maxWidth: 220)
        }
        .foregroundStyle(Brand.white)
    }
}

private struct BusyCard: View {
    let text: String
    var body: some View {
        Card {
            ProgressView().tint(Brand.white)
            Text(text).font(.headline)
        }
    }
}

private struct ProblemCard: View {
    let message: String
    var button = "Grabar de nuevo"
    let action: () -> Void
    var body: some View {
        Card {
            Image(systemName: "exclamationmark.circle").font(.largeTitle).foregroundStyle(Brand.red).accessibilityHidden(true)
            Text(message).font(.headline).multilineTextAlignment(.center)
            Button(button, action: action).buttonStyle(PrimaryButtonStyle())
        }
    }
}

/// Revisar la toma antes de enviarla. No hay video: se repite la figura de puntos tal como se enviará.
private struct ReviewPanel: View {
    let draft: TakeDraft
    let m: RecordTakeViewModel

    var body: some View {
        Card {
            Text("Revisa tu toma").font(.headline)
            SkeletonReplay(recording: draft.recording, imageAspect: draft.imageAspect,
                           mirrored: draft.request.camera == CameraPosition.front.rawValue)
                .frame(maxHeight: 220)
                .accessibilityLabel("Animación de los puntos de tu seña")
            Text("Solo se envían estos puntos, nunca tu imagen · \(String(format: "%.1f", Double(draft.metrics.durationMs) / 1000)) s")
                .font(.footnote).foregroundStyle(Brand.muted).multilineTextAlignment(.center)
            HStack(spacing: 12) {
                Button("Repetir") { m.retake() }.buttonStyle(SecondaryButtonStyle())
                Button("Enviar toma") { Task { await m.send() } }.buttonStyle(PrimaryButtonStyle())
            }
        }
    }
}

/// Repite en bucle la figura de puntos de una toma (pose y manos de MediaPipe), al ritmo en que se grabó.
struct SkeletonReplay: View {
    let recording: KeypointRecording
    /// Alto / ancho de la imagen analizada.
    let imageAspect: Double
    /// Frontal: se muestra como espejo, como la persona se vio al grabar.
    let mirrored: Bool
    @State private var start = Date()

    // Pose (índices 0-24): cara, hombros, brazos y cadera.
    private static let pose: [(Int, Int)] = [(11, 12), (11, 13), (13, 15), (12, 14), (14, 16), (11, 23), (12, 24), (23, 24),
                                             (0, 2), (2, 7), (0, 5), (5, 8), (9, 10)]
    // Mano (21 puntos): palma y cinco dedos.
    private static let hand: [(Int, Int)] = [(0, 1), (1, 2), (2, 3), (3, 4), (0, 5), (5, 6), (6, 7), (7, 8), (5, 9), (9, 10), (10, 11),
                                             (11, 12), (9, 13), (13, 14), (14, 15), (15, 16), (13, 17), (17, 18), (18, 19), (19, 20), (0, 17)]

    var body: some View {
        TimelineView(.animation) { tl in
            Canvas { ctx, size in
                guard let i = frameIndex(at: tl.date) else { return }
                let v = recording.frames[i]
                func pt(_ x: Float, _ y: Float) -> CGPoint {
                    CGPoint(x: CGFloat(mirrored ? 1 - x : x) * size.width, y: CGFloat(y) * size.height)
                }
                func draw(_ edges: [(Int, Int)], offset: Int, stride: Int, color: Color, width: CGFloat) {
                    var path = Path()
                    for (a, b) in edges {
                        let ax = v[offset + a * stride], ay = v[offset + a * stride + 1]
                        let bx = v[offset + b * stride], by = v[offset + b * stride + 1]
                        guard ax != 0 || ay != 0, bx != 0 || by != 0 else { continue }
                        path.move(to: pt(ax, ay)); path.addLine(to: pt(bx, by))
                    }
                    ctx.stroke(path, with: .color(color), style: StrokeStyle(lineWidth: width, lineCap: .round))
                }
                let ok = recording.valid[i]
                draw(Self.pose, offset: KeypointLayout.poseOffset, stride: 4, color: ok ? Brand.go : Brand.muted, width: 3)
                draw(Self.hand, offset: KeypointLayout.leftHandOffset, stride: 3, color: Brand.white, width: 2)
                draw(Self.hand, offset: KeypointLayout.rightHandOffset, stride: 3, color: Brand.white, width: 2)
            }
        }
        .aspectRatio(CGFloat(1 / max(imageAspect, 0.1)), contentMode: .fit)
        .background(Brand.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .onAppear { start = Date() }
    }

    private func frameIndex(at date: Date) -> Int? {
        guard let total = recording.timestampsMs.last, !recording.frames.isEmpty else { return nil }
        // Medio segundo de pausa al final de cada vuelta.
        let t = (date.timeIntervalSince(start) * 1000).truncatingRemainder(dividingBy: total + 500)
        return recording.timestampsMs.lastIndex { $0 <= t } ?? 0
    }
}

private struct CompleteCard: View {
    let m: RecordTakeViewModel
    let done: () -> Void
    var body: some View {
        Card {
            Image(systemName: "checkmark.seal.fill").font(.largeTitle).foregroundStyle(Brand.go).accessibilityHidden(true)
            Text("¡«\(m.target.title)» completa!").font(.title3.bold()).multilineTextAlignment(.center)
            if let s = m.lastProgress?.signers, let t = m.lastProgress?.target {
                Text("Ya somos \(s) de \(t) personas para esta palabra.").font(.subheadline).multilineTextAlignment(.center)
            }
            if m.takesQueued > 0 {
                Text("\(m.takesQueued) toma(s) se enviarán cuando haya conexión.").font(.footnote).foregroundStyle(Brand.muted)
            }
            Button("Listo", action: done).buttonStyle(PrimaryButtonStyle())
            if m.canRecordMore {
                Button("Grabar otra toma (opcional)") { m.recordExtra() }.buttonStyle(SecondaryButtonStyle())
            }
        }
    }
}
