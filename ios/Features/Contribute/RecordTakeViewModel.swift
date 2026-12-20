import AVFoundation
import Foundation
import Observation
import UIKit
import LisaCore

/// Qué se está grabando: una palabra del vocabulario o una palabra propuesta por la persona.
enum ContributionTarget: Hashable, Identifiable {
    case word(label: String)
    case suggestion(id: String, word: String)

    var id: String {
        switch self {
        case .word(let l): return "w:\(l)"
        case .suggestion(let id, _): return "s:\(id)"
        }
    }
    var title: String {
        switch self {
        case .word(let l): return l.replacingOccurrences(of: "_", with: " ")
        case .suggestion(_, let w): return w
        }
    }
    var kind: ClipKind {
        if case .suggestion = self { return .suggestion }
        return .vocabulary
    }
    var label: String? { if case .word(let l) = self { return l }; return nil }
    var suggestionId: String? { if case .suggestion(let id, _) = self { return id }; return nil }
}

/// Toma procesada y aprobada por el control de calidad, esperando que la persona la revise.
/// Solo contiene puntos: no existe video de la toma en ningún momento.
struct TakeDraft: Identifiable {
    let id = UUID()
    let metrics: TakeMetrics
    /// Puntos en el orden del modelo, para la animación de revisión.
    let recording: KeypointRecording
    /// CSV con el formato de la tesis: es lo único que se sube.
    let csv: Data
    let imageAspect: Double
    let request: UploadRequest
}

/// Grabar una palabra: encuadre (misma guía que Reconocer) → cuenta 3-2-1 → toma de hasta 4 s
/// que se corta sola al bajar las manos → control de calidad → revisión → envío.
/// MediaPipe procesa cada cuadro en el teléfono y solo se guardan los puntos; la imagen se
/// descarta al momento. La figura debe seguir en verde toda la toma o se repite.
/// Nada se sube sin que la persona lo revise y pulse «Enviar».
@MainActor
@Observable
final class RecordTakeViewModel {
    enum Phase: Equatable {
        case intro
        case framing
        case countdown(Int)
        case recording(progress: Double)
        case checking
        case review
        case sending
        case problem(String)
        case complete
        case error(String)
    }

    let target: ContributionTarget
    private(set) var phase: Phase = .intro
    private(set) var framing: FramingState = .searching(issue: .noPerson)
    private(set) var draft: TakeDraft?
    /// Tomas aceptadas por el servidor para esta palabra.
    private(set) var takesAccepted: Int
    /// Tomas guardadas en el teléfono que se enviarán cuando haya red.
    private(set) var takesQueued = 0
    private(set) var lastProgress: LabelProgress?
    /// Aviso breve tras enviar una toma.
    private(set) var notice: String?
    private(set) var position: CameraPosition = .front
    private(set) var camera: CameraController?
    var isLandscape = false

    let rules: ContributionRules
    private let store: ContributionStore
    private let contracts: ContractStore
    private let monitor = TakeFrameMonitor()
    private var extractor: HolisticExtractor?
    private var framingMachine: FramingStateMachine
    private var autoStop: TakeAutoStop
    private var frames: [KeypointFrame] = []
    private var recordingStart: TimeInterval?
    /// Cuadros de la toma en los que la figura no estaba en verde.
    private var offFrameFrames = 0
    private var countdownTask: Task<Void, Never>?
    private var maxTimer: Task<Void, Never>?
    private let haptics = UINotificationFeedbackGenerator()
    private let tick = UIImpactFeedbackGenerator(style: .light)

    /// Un margen bajo el máximo del servidor.
    private var recordingLimit: Double { Double(rules.maxDurationMs) / 1000 - 0.25 }

    private static func makeAutoStop(_ rules: ContributionRules) -> TakeAutoStop {
        TakeAutoStop(minSeconds: Double(rules.minDurationMs) / 1000 + 0.1,
                     maxSeconds: Double(rules.maxDurationMs) / 1000 - 0.25)
    }

    var takesTotal: Int { takesAccepted + takesQueued }
    var minTakes: Int { rules.minTakesPerLabel }
    var canRecordMore: Bool { takesTotal < rules.maxTakesPerLabel }
    var framingMessage: String { framingMachine.message }

    init(target: ContributionTarget, store: ContributionStore, contracts: ContractStore) {
        self.target = target
        self.store = store
        self.contracts = contracts
        self.rules = store.rules
        self.autoStop = Self.makeAutoStop(store.rules)
        var fm = FramingStateMachine(guidance: contracts.framing)
        fm.camera = .front
        self.framingMachine = fm
        switch target {
        case .word(let l): takesAccepted = store.myTakes(label: l)
        case .suggestion(let id, _): takesAccepted = store.myTakes(suggestion: id)
        }
        if takesAccepted >= rules.maxTakesPerLabel { phase = .complete }
    }

    // MARK: Cámara

    func startCamera() async {
        if extractor == nil {
            guard let path = HolisticExtractor.modelPath() else {
                phase = .error("Falta el modelo de MediaPipe en esta versión de la app. Sin él no se pueden revisar las tomas.")
                return
            }
            do { extractor = try HolisticExtractor(modelPath: path, options: contracts.model.landmarker.mobileOptions) }
            catch { phase = .error("No se pudo iniciar el detector de manos y cuerpo.") ; return }
        }
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized: break
        case .notDetermined:
            guard await AVCaptureDevice.requestAccess(for: .video) else { return permissionDenied() }
        default: return permissionDenied()
        }
        guard let extractor else { return }
        let cam = CameraController(analyzer: extractor, position: position == .front ? .front : .back)
        // Mismo modo que Reconocer: cada cuadro analizado es un cuadro de puntos (igual que al inferir).
        let monitor = self.monitor
        cam.onSampleBuffer = { buffer in monitor.append(buffer) }
        cam.onAnalysis = { [weak self] a in Task { @MainActor in self?.handle(a) } }
        camera = cam
        do { try await cam.start(mirrorPreview: position == .front) }
        catch { phase = .error("No se pudo abrir la cámara.") }
    }

    func stopCamera() {
        countdownTask?.cancel(); maxTimer?.cancel()
        monitor.cancel()
        camera?.onAnalysis = nil
        camera?.onSampleBuffer = nil
        camera?.stop()
    }

    /// Frontal: la persona se graba a sí misma. Trasera: alguien más le sostiene el teléfono.
    func switchCamera() async {
        guard phase == .framing || phase == .intro else { return }
        stopCamera()
        position = position == .front ? .back : .front
        framingMachine.camera = position
        framingMachine.reset()
        framing = framingMachine.state
        await startCamera()
    }

    private func permissionDenied() {
        phase = .error("LISA Mx necesita la cámara para grabar tus señas. Actívala en Ajustes > LISA Mx > Cámara.")
    }

    // MARK: Flujo

    func beginFraming() {
        guard phase == .intro || isProblem else { return }
        draft = nil
        phase = canRecordMore ? .framing : .complete
    }

    private var isProblem: Bool { if case .problem = phase { return true }; return false }

    /// Cuenta regresiva y toma.
    func startTake() {
        guard phase == .framing, framing.isReady, canRecordMore else { return }
        notice = nil
        countdownTask = Task { [weak self] in
            for n in stride(from: 3, through: 1, by: -1) {
                guard let self, !Task.isCancelled else { return }
                self.phase = .countdown(n)
                self.tick.impactOccurred()
                try? await Task.sleep(for: .seconds(1))
            }
            guard let self, !Task.isCancelled else { return }
            self.beginRecording()
        }
    }

    private func beginRecording() {
        frames = []
        recordingStart = nil
        offFrameFrames = 0
        autoStop = Self.makeAutoStop(rules)
        monitor.start()
        phase = .recording(progress: 0)
        haptics.notificationOccurred(.success)
        let limit = recordingLimit
        maxTimer = Task { [weak self] in
            // Respaldo por si el detector no entrega cuadros: corta al máximo de todas formas.
            try? await Task.sleep(for: .seconds(limit))
            guard let self, !Task.isCancelled else { return }
            if case .recording = self.phase { await self.finishTake() }
        }
    }

    func stopTakeManually() {
        guard case .recording = phase else { return }
        Task { await finishTake() }
    }

    func cancelCountdown() {
        countdownTask?.cancel()
        if case .countdown = phase { phase = .framing }
    }

    private func handle(_ a: FrameAnalysis) {
        isLandscape = a.observation.isLandscape
        framing = framingMachine.update(a.observation)
        guard case .recording = phase, let kp = a.keypoints else { return }
        // La figura debe seguir en verde: si sale, se corta y se pide repetir.
        if !framing.isReady {
            offFrameFrames += 1
            Task { await finishTake() }
            return
        }
        if recordingStart == nil { recordingStart = kp.timestamp }
        guard let start = recordingStart, kp.timestamp >= start else { return }
        frames.append(kp)
        let elapsed = kp.timestamp - start
        phase = .recording(progress: min(1, elapsed / recordingLimit))
        let aspect: Float = a.observation.isLandscape ? 9.0 / 16.0 : 16.0 / 9.0
        if autoStop.update(values: kp.values, elapsed: elapsed, imageAspect: aspect) {
            Task { await finishTake() }
        }
    }

    private func finishTake() async {
        guard case .recording = phase else { return }
        maxTimer?.cancel()
        phase = .checking
        // El análisis es síncrono: no quedan cuadros en camino. La imagen nunca se guardó.
        let capture = monitor.finish()
        let kept = frames
        frames = []
        guard let capture, let first = kept.first, let last = kept.last else {
            haptics.notificationOccurred(.warning)
            phase = .problem(offFrameFrames > 0 ? TakeProblem.leftFrame.message : "No se detectó a nadie durante la toma. Intenta de nuevo.")
            return
        }
        let metrics = TakeMetrics(durationMs: Int(((last.timestamp - first.timestamp) * 1000).rounded()),
                                  analyzedFrames: kept.count, poseFrames: kept.filter(\.hasPose).count,
                                  admissibleFrames: kept.filter(\.isAdmissible).count, offFrameFrames: offFrameFrames)
        var problems = TakeQuality.problems(metrics, rules: rules)
        if capture.rotated { problems.insert(.rotated, at: 0) }
        if let problem = problems.first {
            haptics.notificationOccurred(.warning)
            phase = .problem(problem.message)
            return
        }
        let recording = KeypointRecording(frames: kept, startTime: first.timestamp, take: takesTotal + 1,
                                          classification: target.label ?? target.suggestionId ?? "")
        let fps = (metrics.fps * 100).rounded() / 100
        let request = UploadRequest(kind: target.kind, label: target.label, suggestionId: target.suggestionId,
                                    durationMs: metrics.durationMs, fps: fps,
                                    validFrameRatio: (metrics.validFrameRatio * 1000).rounded() / 1000,
                                    device: AppConfig.deviceModel, appVersion: AppConfig.appVersion,
                                    imageWidth: capture.width, imageHeight: capture.height, camera: position.rawValue)
        draft = TakeDraft(metrics: metrics, recording: recording, csv: recording.csvData(),
                          imageAspect: capture.width > 0 ? Double(capture.height) / Double(capture.width) : 9.0 / 16.0,
                          request: request)
        phase = .review
    }

    /// La persona revisó la toma y quiere enviarla.
    func send() async {
        guard phase == .review, let d = draft else { return }
        phase = .sending
        let outcome = await store.submit(d.request, keypointsCSV: d.csv)
        draft = nil
        switch outcome {
        case .accepted(let r):
            takesAccepted = r.myTakes ?? (takesAccepted + 1)
            lastProgress = r.progress
            notice = "Toma \(takesTotal) enviada. ¡Gracias!"
        case .queued(let message):
            takesQueued += 1
            notice = "Toma \(takesTotal) guardada. \(message)"
        case .discarded(let message):
            phase = .problem(message)
            return
        }
        haptics.notificationOccurred(.success)
        framingMachine.reset()
        framing = framingMachine.state
        phase = takesTotal >= minTakes ? .complete : .framing
    }

    /// Descarta la toma revisada y vuelve a grabar.
    func retake() {
        draft = nil
        phase = canRecordMore ? .framing : .complete
    }

    /// Después de completar, grabar tomas extra (hasta el máximo).
    func recordExtra() {
        guard canRecordMore else { return }
        phase = .framing
    }
}
