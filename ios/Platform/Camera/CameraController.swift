@preconcurrency import AVFoundation
import UIKit
import LisaCore

/// Captura de cámara fuera del hilo principal.
/// - Trasera (predeterminada, modo intérprete): quien sostiene el iPhone apunta a la persona que signa.
/// - Frontal (práctica): la persona se ve a sí misma; solo la vista previa se espeja.
/// - Los cuadros que analiza el detector NUNCA van espejados (`mirror_model_input = false`).
/// - Reconocer y Practicar no graban nada: cada cuadro se analiza y se descarta.
///   Solo la pantalla de contribución usa `onSampleBuffer`, para medir el tamaño de imagen y si el teléfono giró. Nunca se graba video.
final class CameraController: NSObject, @unchecked Sendable {
    enum Failure: Error { case noCamera, cannotAddInput, cannotAddOutput }

    let session = AVCaptureSession()
    let previewLayer: AVCaptureVideoPreviewLayer

    /// Se llama en la cola de video con cada cuadro analizado.
    var onAnalysis: (@Sendable (FrameAnalysis) -> Void)?
    /// FPS efectivos de análisis (media móvil). El contrato espera 30 ± 4.5.
    private(set) var effectiveFPS: Double = 0
    /// Contribución: recibe TODOS los cuadros (antes del análisis) para escribir el video.
    /// Se llama en la cola de video; debe ser rápido.
    var onSampleBuffer: (@Sendable (CMSampleBuffer) -> Void)?
    /// Si es `true`, el detector corre en otra cola y se salta cuadros cuando va lento.
    /// Reconocer y Contribuir lo dejan en `false` (cada cuadro analizado es un cuadro de puntos).
    var analyzeAsynchronously = false
    /// Se llama en la cola de sesión cuando la cámara se interrumpe o falla.
    var onInterruption: (@Sendable (Bool) -> Void)?

    private let sessionQueue = DispatchQueue(label: "mx.isc.lisa.session")
    private let videoQueue = DispatchQueue(label: "mx.isc.lisa.video", qos: .userInitiated)
    private let output = AVCaptureVideoDataOutput()
    private let analyzer: FrameAnalyzer
    private var device: AVCaptureDevice?
    private var rotationCoordinator: AVCaptureDevice.RotationCoordinator?
    private var rotationObservations: [NSKeyValueObservation] = []
    private var isConfigured = false

    private var lastAnalysis: CFTimeInterval = 0
    private let analysisQueue = DispatchQueue(label: "mx.isc.lisa.analysis", qos: .userInitiated)
    private let busyLock = NSLock()
    private var analysisBusy = false

    let position: AVCaptureDevice.Position

    init(analyzer: FrameAnalyzer, position: AVCaptureDevice.Position = .back) {
        self.analyzer = analyzer
        self.position = position
        previewLayer = AVCaptureVideoPreviewLayer(session: session)
        previewLayer.videoGravity = .resizeAspect // sin recorte: la silueta coincide con la imagen
        super.init()
    }

    /// Solo la cámara frontal admite vista en espejo; la trasera se ve tal cual.
    func setPreviewMirrored(_ mirrored: Bool) {
        guard let c = previewLayer.connection, c.isVideoMirroringSupported else { return }
        c.automaticallyAdjustsVideoMirroring = false
        c.isVideoMirrored = position == .front && mirrored
    }

    func start(mirrorPreview: Bool) async throws {
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            sessionQueue.async { [self] in
                do {
                    if !isConfigured { try configure() }
                    session.startRunning()
                    DispatchQueue.main.async { [self] in
                        setPreviewMirrored(mirrorPreview)
                        setUpRotation()
                    }
                    cont.resume()
                } catch {
                    cont.resume(throwing: error)
                }
            }
        }
    }

    func stop() {
        sessionQueue.async { [session] in
            if session.isRunning { session.stopRunning() }
        }
    }

    private func configure() throws {
        session.beginConfiguration()
        defer { session.commitConfiguration() }

        // 16:9 como el entrenamiento (contrato: aspect_ratio 16:9). 720p basta para los puntos.
        session.sessionPreset = .hd1280x720

        guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: position) else {
            throw Failure.noCamera
        }
        self.device = device
        let input = try AVCaptureDeviceInput(device: device)
        guard session.canAddInput(input) else { throw Failure.cannotAddInput }
        session.addInput(input)

        // Objetivo de 30 FPS (contrato: target_fps 30).
        try? device.lockForConfiguration()
        let fps = CMTime(value: 1, timescale: 30)
        if device.activeFormat.videoSupportedFrameRateRanges.contains(where: { $0.maxFrameRate >= 30 }) {
            device.activeVideoMinFrameDuration = fps
            device.activeVideoMaxFrameDuration = fps
        }
        device.unlockForConfiguration()

        output.videoSettings = [kCVPixelBufferPixelFormatTypeKey as String: analyzer.pixelFormat] // BGRA para MediaPipe
        output.alwaysDiscardsLateVideoFrames = true // búfer acotado: nunca se acumulan cuadros
        output.setSampleBufferDelegate(self, queue: videoQueue)
        guard session.canAddOutput(output) else { throw Failure.cannotAddOutput }
        session.addOutput(output)

        if let c = output.connection(with: .video) {
            // La imagen para el modelo va SIN espejo.
            if c.isVideoMirroringSupported {
                c.automaticallyAdjustsVideoMirroring = false
                c.isVideoMirrored = false
            }
        }

        NotificationCenter.default.addObserver(self, selector: #selector(interrupted), name: AVCaptureSession.wasInterruptedNotification, object: session)
        NotificationCenter.default.addObserver(self, selector: #selector(interruptionEnded), name: AVCaptureSession.interruptionEndedNotification, object: session)
        isConfigured = true
    }

    /// Mantiene la imagen nivelada con el horizonte según cómo se sostenga el iPhone,
    /// tanto en la vista previa como en los cuadros que se analizan.
    @MainActor
    private func setUpRotation() {
        guard rotationCoordinator == nil, let device else { return }
        let coordinator = AVCaptureDevice.RotationCoordinator(device: device, previewLayer: previewLayer)
        rotationCoordinator = coordinator
        applyRotation(coordinator)
        rotationObservations = [
            coordinator.observe(\.videoRotationAngleForHorizonLevelPreview, options: .new) { [weak self] c, _ in
                DispatchQueue.main.async { self?.applyRotation(c) }
            },
            coordinator.observe(\.videoRotationAngleForHorizonLevelCapture, options: .new) { [weak self] c, _ in
                DispatchQueue.main.async { self?.applyRotation(c) }
            }
        ]
    }

    @MainActor
    private func applyRotation(_ c: AVCaptureDevice.RotationCoordinator) {
        let previewAngle = c.videoRotationAngleForHorizonLevelPreview
        if let pc = previewLayer.connection, pc.isVideoRotationAngleSupported(previewAngle) {
            pc.videoRotationAngle = previewAngle
        }
        let captureAngle = c.videoRotationAngleForHorizonLevelCapture
        sessionQueue.async { [output] in
            if let oc = output.connection(with: .video), oc.isVideoRotationAngleSupported(captureAngle) {
                oc.videoRotationAngle = captureAngle
            }
        }
    }

    @objc private func interrupted(_ n: Notification) { onInterruption?(true) }
    @objc private func interruptionEnded(_ n: Notification) { onInterruption?(false) }

    deinit {
        NotificationCenter.default.removeObserver(self)
        rotationObservations.forEach { $0.invalidate() }
    }
}

extension CameraController: AVCaptureVideoDataOutputSampleBufferDelegate {
    func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        onSampleBuffer?(sampleBuffer)
        let now = CACurrentMediaTime()
        guard now - lastAnalysis >= analyzer.minimumInterval else { return }
        if lastAnalysis > 0 {
            let fps = 1 / max(now - lastAnalysis, 0.001)
            effectiveFPS = effectiveFPS == 0 ? fps : effectiveFPS * 0.9 + fps * 0.1
        }
        lastAnalysis = now
        let t = CMSampleBufferGetPresentationTimeStamp(sampleBuffer).seconds
        let timestamp = t.isFinite ? t : now
        guard analyzeAsynchronously else {
            guard let analysis = analyzer.analyze(sampleBuffer, timestamp: timestamp) else { return }
            onAnalysis?(analysis)
            return
        }
        busyLock.lock()
        let busy = analysisBusy
        if !busy { analysisBusy = true }
        busyLock.unlock()
        guard !busy else { return } // el detector sigue con el cuadro anterior: este solo va al video
        analysisQueue.async { [self] in
            defer { busyLock.lock(); analysisBusy = false; busyLock.unlock() }
            guard let analysis = analyzer.analyze(sampleBuffer, timestamp: timestamp) else { return }
            onAnalysis?(analysis)
        }
    }
}
