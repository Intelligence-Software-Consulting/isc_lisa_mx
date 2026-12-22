import SwiftUI
import AVFoundation
import LisaCore

/// Orquesta cámara → guía de encuadre → ventana de 30 cuadros → motor → decisión.
/// Con el backend real usa los 226 valores de MediaPipe y la LSTM v46; si faltan los modelos,
/// cae al modo simulado y la UI lo marca con «SIMULACIÓN».
@MainActor
@Observable
final class RecognizeViewModel {
    // Estado visible
    private(set) var phase: RecognitionPhase = .permission
    private(set) var framing: FramingState = .searching(issue: .noPerson)
    private(set) var message: String = ""
    private(set) var tokens: [String] = []
    /// Ids de etiqueta de `tokens`, en el mismo orden (para la calificación ✓/✗).
    private(set) var tokenLabels: [String] = []
    private(set) var lastResult: (label: String, probability: Float)?
    private(set) var isSimulated: Bool
    private(set) var captureProgress: Double = 0
    private(set) var diagnostics = Diagnostics()
    /// Las 3 palabras más probables del último instante (promedio de ~0.7 s).
    private(set) var candidates: [CandidateItem] = []
    /// Modo «Practica una seña»: palabra elegida, resultado del intento y avance.
    let practiceTarget: LabelSet.Label?
    private(set) var practiceOutcome: PracticeEvaluator.Verdict = .pending
    private(set) var practiceProgress: Double = 0
    private(set) var practiceStats = PracticeStats()

    struct PracticeStats: Equatable {
        var attempts = 0
        var perfect = 0
        var close = 0
    }

    struct CandidateItem: Identifiable, Equatable {
        let id: Int
        let label: String
        let probability: Float
    }

    struct Diagnostics {
        var fps: Double = 0
        var lastLatencyMs: Double = 0
        var lastTop: String = ""
    }

    let camera: CameraController
    let contracts: ContractStore

    private var framingMachine: FramingStateMachine
    /// Orientación del último cuadro: la normalización del modelo v2 necesita la relación de aspecto.
    private var lastIsLandscape = true
    private var flow: RecognitionFlow
    private var pipeline: RecognitionPipeline
    private let engine: any InferenceEngine
    private var inferenceInFlight = false
    private var resultTask: Task<Void, Never>?
    private var candidateTracker: CandidateTracker
    private var practice: PracticeEvaluator?
    private var practiceResultTask: Task<Void, Never>?
    private var lastAnnouncement: (text: String, at: Date)?
    private let speech = AVSpeechSynthesizer()
    private let haptics = UINotificationFeedbackGenerator()
    private var mirrorPreview = true

    // Solo modo simulado
    private var simulatedCaptureSeconds: Double = 0
    private var lastObservationTime: TimeInterval?

    var hapticsEnabled = true

    let cameraPosition: CameraPosition

    init(contracts: ContractStore, backend: RecognitionBackend, manualMode: Bool, camera position: CameraPosition,
         practiceTarget: LabelSet.Label? = nil) {
        self.practiceTarget = practiceTarget
        self.practice = practiceTarget.map { PracticeEvaluator(target: $0.index) }
        self.candidateTracker = CandidateTracker(window: contracts.model.decision.voteWindow)
        self.contracts = contracts
        self.engine = backend.engine
        self.isSimulated = !backend.isReal
        self.cameraPosition = position
        self.camera = CameraController(analyzer: backend.analyzer, position: position == .back ? .back : .front)
        var fm = FramingStateMachine(guidance: contracts.framing)
        fm.camera = position
        self.framingMachine = fm
        self.flow = RecognitionFlow(manualMode: manualMode)
        self.pipeline = RecognitionPipeline(contract: contracts.model)
    }

    // MARK: Ciclo de vida

    func start(mirrorPreview: Bool) async {
        self.mirrorPreview = mirrorPreview
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized: break
        case .notDetermined:
            guard await AVCaptureDevice.requestAccess(for: .video) else { return apply(.permissionDenied) }
        default:
            return apply(.permissionDenied)
        }
        apply(.permissionGranted)

        camera.onAnalysis = { [weak self] analysis in
            Task { @MainActor in self?.handle(analysis) }
        }
        camera.onInterruption = { [weak self] interrupted in
            Task { @MainActor in self?.apply(interrupted ? .cameraFailed(.cameraInterrupted) : .cameraStarted) }
        }
        do {
            try await engine.warmUp()
            try await camera.start(mirrorPreview: mirrorPreview)
            apply(.cameraStarted)
        } catch {
            apply(.cameraFailed(.cameraUnavailable))
        }
    }

    func stop() {
        resultTask?.cancel()
        practiceResultTask?.cancel()
        camera.onAnalysis = nil
        camera.stop()
    }

    func setMirrorPreview(_ on: Bool) {
        mirrorPreview = on
        camera.setPreviewMirrored(on)
    }

    func togglePause() {
        if case .paused = phase {
            framingMachine.reset()
            pipeline.reset()
            apply(.resume)
            Task { try? await camera.start(mirrorPreview: mirrorPreview) }
        } else {
            apply(.pause)
            camera.stop()
        }
    }

    func setManualMode(_ on: Bool) { flow.manualMode = on }

    func clearTokens() {
        pipeline.reset(keepTokens: false)
        tokens = []
        tokenLabels = []
        lastResult = nil
    }

    /// Termina la frase: devuelve sus palabras para calificarlas (solo con el modelo real) y la borra.
    func finishPhrase() -> FeedbackDraft? {
        let draft = isSimulated || tokenLabels.isEmpty ? nil
            : FeedbackDraft(labels: Array(zip(tokenLabels, tokens)).map { (id: $0.0, displayName: $0.1) })
        clearTokens()
        return draft
    }

    func speakLastResult() {
        guard let label = lastResult?.label else { return }
        let u = AVSpeechUtterance(string: label)
        u.voice = AVSpeechSynthesisVoice(language: "es-MX")
        speech.speak(u)
    }

    // MARK: Cuadros

    private func handle(_ analysis: FrameAnalysis) {
        guard phase.acceptsFrames else { return }
        let obs = analysis.observation
        lastIsLandscape = obs.isLandscape
        let wasReady = framing.isReady
        framing = framingMachine.update(obs)
        if framing.isReady != wasReady {
            apply(.framingChanged(isReady: framing.isReady))
            if framing.isReady, hapticsEnabled { haptics.notificationOccurred(.success) }
            // Contrato: al perder el encuadre se vacía la ventana.
            if !framing.isReady && !flow.manualMode { pipeline.reset() }
        }
        diagnostics.fps = camera.effectiveFPS

        let canCapture: Bool = {
            switch phase {
            case .ready, .capture, .result, .uncertain, .inference: return true
            default: return false
            }
        }()

        if let keypoints = analysis.keypoints {
            guard canCapture else { updateMessage(); return }
            handleReal(keypoints)
        } else {
            guard canCapture else { updateMessage(); return }
            handleSimulated(obs)
        }
        updateMessage()
    }

    /// Flujo real y continuo del contrato.
    private func handleReal(_ frame: KeypointFrame) {
        pipeline.imageAspect = lastIsLandscape ? 9.0 / 16.0 : 16.0 / 9.0
        let action = pipeline.ingest(frame)
        // Manos en reposo: no hay seña, así que no se muestran candidatas viejas.
        if pipeline.isIdle, !candidates.isEmpty { resetCandidates() }
        switch action {
        case .none:
            captureProgress = pipeline.captureProgress
            if case .ready = phase, captureProgress > 0 { apply(.captureProgress(captureProgress)) }
            else if case .capture = phase { apply(.captureProgress(captureProgress)) }
        case .episodeEnded(let decision):
            // Se bajaron las manos: una sola decisión por seña (22-dic).
            resetCandidates()
            if practice == nil { handleDecision(decision) }
        case .reset(let decision):
            captureProgress = 0
            resetCandidates()
            if practice == nil { handleDecision(decision) }
            // Se bajaron las manos: el intento de práctica empieza de nuevo (si no se está mostrando un resultado).
            if practiceResultTask == nil { practice?.reset(); practiceProgress = 0 }
        case .infer(let input):
            captureProgress = 1
            // Búfer acotado: si el motor sigue ocupado, se descarta esta ventana (llega otra en 2 cuadros).
            guard !inferenceInFlight else { return }
            inferenceInFlight = true
            let aspect: Float = lastIsLandscape ? 9.0 / 16.0 : 16.0 / 9.0
            Task { [engine] in
                defer { inferenceInFlight = false }
                do {
                    let out = try await engine.predict(input.with(imageAspect: aspect))
                    diagnostics.lastLatencyMs = out.latency * 1000
                    if let top = out.top {
                        diagnostics.lastTop = "\(contracts.labels[top.index]?.displayName ?? "?") \(Int(top.probability * 100)) %"
                    }
                    updateCandidates(with: out)
                    if practice != nil { handlePractice(out) } else { handleDecision(pipeline.handle(out)) }
                } catch {
                    apply(.engineFailed(String(describing: error)))
                }
            }
        }
    }

    private func updateCandidates(with out: ModelOutput) {
        candidateTracker.ingest(out)
        candidates = candidateTracker.top(3).map {
            CandidateItem(id: $0.index, label: contracts.labels[$0.index]?.displayName ?? "#\($0.index)", probability: $0.probability)
        }
    }

    private func resetCandidates() {
        candidateTracker.reset()
        candidates = []
    }

    /// Práctica: solo se verifica la palabra elegida. El resultado se muestra 2.5 s y empieza otro intento.
    private func handlePractice(_ out: ModelOutput) {
        guard practiceResultTask == nil, var p = practice else { return }
        let verdict = p.ingest(out)
        practice = p
        practiceProgress = p.progress
        guard verdict != .pending else { return }
        practiceOutcome = verdict
        practiceStats.attempts += 1
        switch verdict {
        case .perfect: practiceStats.perfect += 1
        case .close: practiceStats.close += 1
        default: break
        }
        if hapticsEnabled {
            if case .tryAgain = verdict { haptics.notificationOccurred(.warning) } else { haptics.notificationOccurred(.success) }
        }
        updateMessage()
        practiceResultTask = Task {
            try? await Task.sleep(for: .seconds(2.5))
            guard !Task.isCancelled else { return }
            practiceOutcome = .pending
            practice?.reset()
            practiceProgress = 0
            pipeline.reset()
            resetCandidates()
            practiceResultTask = nil
            updateMessage()
        }
    }

    private func handleDecision(_ d: RecognitionPipeline.Decision) {
        switch d {
        case .accepted(let i, let p):
            lastResult = (contracts.labels[i]?.displayName ?? "#\(i)", p)
            let words = pipeline.policy.tokens.compactMap { contracts.labels[$0] }
            tokens = words.map(\.displayName)
            tokenLabels = words.map(\.id)
            apply(.accepted(labelIndex: i, probability: p))
            if hapticsEnabled { haptics.notificationOccurred(.success) }
            scheduleReturnToReady()
        case .uncertain:
            apply(.noConsensus)
            scheduleReturnToReady()
        case .repeated, .pending:
            break
        }
    }

    /// Modo simulado: la captura avanza con cuadros "admisibles" según Vision.
    private func handleSimulated(_ obs: BodyObservation) {
        let dt = lastObservationTime.map { min(max(obs.timestamp - $0, 0), 0.2) } ?? 0
        lastObservationTime = obs.timestamp
        switch phase {
        case .ready, .capture: advanceSimulated(obs, dt: dt)
        default: break
        }
    }

    private func advanceSimulated(_ obs: BodyObservation, dt: Double) {
        let admissible = obs.leftShoulder != nil && obs.rightShoulder != nil && obs.handsVisible > 0
        guard admissible else { return }
        let windowSeconds = Double(contracts.model.sequence.windowFrames) / contracts.model.sequence.targetFps
        simulatedCaptureSeconds += dt
        captureProgress = min(1, simulatedCaptureSeconds / windowSeconds)
        if captureProgress < 1 { apply(.captureProgress(captureProgress)); return }
        simulatedCaptureSeconds = 0
        apply(.windowFull)
        guard !inferenceInFlight else { return }
        inferenceInFlight = true
        Task { [engine, contracts] in
            defer { inferenceInFlight = false }
            guard let input = try? ModelInput(values: .init(repeating: 0, count: contracts.model.sequence.windowFrames * KeypointLayout.featuresPerFrame)) else { return }
            var decision: RecognitionPipeline.Decision = .pending
            var local = RecognitionPipeline(contract: contracts.model, uncertainAfterPredictions: contracts.model.decision.voteWindow)
            for _ in 0..<contracts.model.decision.voteWindow {
                guard let out = try? await engine.predict(input) else { break }
                decision = local.handle(out)
                if decision != .pending { break }
            }
            if case .accepted(let i, let p) = decision {
                lastResult = (contracts.labels[i]?.displayName ?? "#\(i)", p)
                if tokens.last != lastResult?.label { tokens = Array((tokens + [lastResult!.label]).suffix(5)) }
                apply(.accepted(labelIndex: i, probability: p))
            } else {
                apply(.noConsensus)
            }
            scheduleReturnToReady()
        }
    }

    private func scheduleReturnToReady() {
        resultTask?.cancel()
        resultTask = Task {
            try? await Task.sleep(for: .seconds(1.5))
            guard !Task.isCancelled else { return }
            apply(.resultShownLongEnough)
        }
    }

    // MARK: Estado y accesibilidad

    private func apply(_ event: RecognitionEvent) {
        phase = flow.send(event)
        if case .framing = phase { simulatedCaptureSeconds = 0; captureProgress = 0 }
        updateMessage()
    }

    private func updateMessage() {
        let text: String
        if let target = practiceTarget?.displayName, let t = Self.practiceText(practiceOutcome, target: target, phase: phase) {
            text = t
        } else {
            text = phaseText
        }
        guard text != message else { return }
        message = text
        announce(text)
    }

    /// Texto del modo práctica, o `nil` para usar el de la fase (encuadre, errores, pausa).
    static func practiceText(_ v: PracticeEvaluator.Verdict, target: String, phase: RecognitionPhase) -> String? {
        switch v {
        case .perfect: return "¡Muy bien! LISA reconoció «\(target)»"
        case .close(let rank, _): return "¡Casi! «\(target)» quedó en el lugar \(rank)"
        case .tryAgain: return "Intenta de nuevo «\(target)»"
        case .pending:
            switch phase {
            case .ready, .capture, .result, .uncertain, .inference: return "Signa «\(target)»"
            default: return nil
            }
        }
    }

    private var phaseText: String {
        let text: String
        switch phase {
        case .permission: text = "Necesitamos permiso de cámara"
        case .cameraWarmup: text = "Preparando cámara…"
        case .paused: text = "Cámara en pausa"
        case .error(let f): text = Self.text(for: f)
        case .inference: text = "Reconociendo…"
        case .uncertain: text = "No pude reconocer la seña; intenta de nuevo"
        case .result: text = lastResult.map { "Reconocí: \($0.label)" } ?? "Listo para signar"
        case .capture: text = "Signa ahora"
        case .ready: text = flow.manualMode ? "Modo manual: signa cuando quieras" : framingMachine.message
        case .framing: text = framingMachine.message
        }
        return text
    }

    /// VoiceOver: anuncia cambios sin saturar (mínimo 1.5 s entre anuncios, salvo resultados).
    private func announce(_ text: String) {
        guard UIAccessibility.isVoiceOverRunning else { return }
        let urgent: Bool = {
            if practiceOutcome != .pending { return true }
            if case .result = phase { return true }; if case .uncertain = phase { return true }; return false
        }()
        let minGap = contracts.framing.timing.announcementMinIntervalSeconds
        if !urgent, let last = lastAnnouncement, Date().timeIntervalSince(last.at) < minGap { return }
        lastAnnouncement = (text, Date())
        UIAccessibility.post(notification: .announcement, argument: text)
    }

    static func text(for f: RecognitionFailure) -> String {
        switch f {
        case .cameraDenied: return "Activa la cámara en Configuración"
        case .cameraUnavailable: return "No se pudo abrir la cámara"
        case .cameraInterrupted: return "La cámara se interrumpió"
        case .engine: return "El reconocimiento no está disponible"
        }
    }
}
