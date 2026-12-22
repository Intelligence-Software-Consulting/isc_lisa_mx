import SwiftUI
import AVFoundation
import PhotosUI
import CoreTransferable
import UniformTypeIdentifiers
import LisaCore

/// Prueba con un video: pasa un video cuadro por cuadro por el MISMO camino que la cámara
/// (MediaPipe Holistic → ventana → modelo → votación) y muestra en pantalla qué tanto detectó
/// y qué palabras reconoció. Además exporta los 226 valores por cuadro en JSON para que
/// `ml/scripts/compare_parity.py` los compare en la Mac contra MediaPipe en Python y Keras.
/// No guarda video: solo los números, y solo cuando tú los compartes.
struct ParityView: View {
    @Environment(ContractStore.self) private var contracts
    @AppStorage(SettingsKey.recognitionModel) private var recognitionModelRaw = RecognitionModelChoice.defaultChoice.rawValue
    @State private var importingFile = false
    @State private var photoItem: PhotosPickerItem?
    @State private var status = "Elige un video de una persona signando (de Fotos o de Archivos)."
    @State private var progress: Double = 0
    @State private var exportURL: URL?
    @State private var running = false
    @State private var summary: ParityRunner.Summary?

    private var modelChoice: RecognitionModelChoice { RecognitionModelChoice(rawValue: recognitionModelRaw) ?? .defaultChoice }

    var body: some View {
        Form {
            Section {
                Text(status).font(.body)
                if running { ProgressView(value: progress) }
                PhotosPicker(selection: $photoItem, matching: .videos) {
                    Label("Elegir video de Fotos…", systemImage: "photo.on.rectangle")
                }
                .disabled(running)
                Button { importingFile = true } label: { Label("Elegir video de Archivos…", systemImage: "folder") }
                    .disabled(running)
            } footer: {
                Text("Usa un video horizontal, con la persona de la cabeza a la cadera. Se procesa en el teléfono: un minuto de video tarda alrededor de un minuto. Usa el modelo elegido en Configuración.")
            }

            if let s = summary {
                Section("Resultado") {
                    LabeledContent("Cuadros procesados", value: "\(s.frames)")
                    LabeledContent("Velocidad", value: String(format: "%.0f cuadros/s", s.processingFPS))
                    LabeledContent("Con persona (pose)", value: percent(s.poseFraction))
                    LabeledContent("Con al menos una mano", value: percent(s.handFraction))
                    LabeledContent("Ventanas analizadas", value: "\(s.inferences)")
                    LabeledContent("Pausas sin seña (manos abajo)", value: "\(s.idleWindows)")
                    VStack(alignment: .leading, spacing: 6) {
                        Text("Palabras reconocidas").font(.subheadline.weight(.semibold))
                        Text(s.words.isEmpty ? "Ninguna con suficiente confianza" : s.words.map { name($0) }.joined(separator: " · "))
                            .font(.body)
                    }
                    if !s.topCandidates.isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("Lo que más vio el modelo").font(.subheadline.weight(.semibold))
                            Text(s.topCandidates.map { "\(name($0.index)) \(Int(($0.share * 100).rounded())) %" }.joined(separator: " · "))
                                .font(.callout).foregroundStyle(Brand.muted)
                        }
                    }
                    if s.handFraction < 0.5 {
                        Text("Se detectaron manos en pocos cuadros: revisa luz, distancia y que el video no esté de lado.")
                            .font(.footnote).foregroundStyle(Brand.red)
                    }
                }
            }

            if let exportURL {
                Section {
                    ShareLink(item: exportURL) { Label("Compartir puntos (JSON)", systemImage: "square.and.arrow.up") }
                } footer: {
                    Text("Para comparar con la laptop: envía el JSON a tu Mac y corre  python3 ml/scripts/compare_parity.py <JSON> <mismo video> <modelo .h5>. Dice si el teléfono detecta los mismos puntos que Python.")
                }
            }
        }
        .navigationTitle("Prueba con un video")
        .fileImporter(isPresented: $importingFile, allowedContentTypes: [.movie, .mpeg4Movie, .quickTimeMovie]) { result in
            switch result {
            case .success(let url):
                // Copiar mientras hay permiso: el archivo puede estar en iCloud o fuera de la app.
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                do {
                    let local = try ParityRunner.copyToTemp(url)
                    Task { await run(local, title: url.lastPathComponent) }
                } catch {
                    status = "No se pudo abrir el video: \(error.localizedDescription)"
                }
            case .failure(let error):
                status = "No se pudo abrir el video: \(error.localizedDescription)"
            }
        }
        .onChange(of: photoItem) { _, item in
            guard let item else { return }
            status = "Cargando video de Fotos…"
            Task {
                do {
                    if let movie = try await item.loadTransferable(type: PickedMovie.self) {
                        await run(movie.url, title: "video de Fotos")
                    } else {
                        status = "No se pudo cargar el video de Fotos."
                    }
                } catch {
                    status = "No se pudo cargar el video de Fotos: \(error.localizedDescription)"
                }
                photoItem = nil
            }
        }
    }

    private func name(_ index: Int) -> String { contracts.labels[index]?.displayName ?? "#\(index)" }
    private func percent(_ x: Double) -> String { "\(Int((x * 100).rounded())) %" }

    @MainActor
    private func run(_ url: URL, title: String) async {
        guard let modelPath = HolisticExtractor.modelPath() else {
            status = "Falta holistic_landmarker.task en la app (ios/App/Model)."; return
        }
        let backend = RecognitionBackend.make(contracts: contracts, choice: modelChoice)
        guard backend.isReal else { status = backend.simulatedReason ?? "Faltan los modelos."; return }
        running = true; progress = 0; exportURL = nil; summary = nil
        status = "Procesando \(title)…"
        let options = contracts.model.landmarker.mobileOptions
        let contract = contracts.model
        let engine = backend.engine
        do {
            let result = try await Task.detached(priority: .userInitiated) {
                try await ParityRunner.process(url: url, modelPath: modelPath, options: options,
                                               contract: contract, engine: engine) { p in
                    Task { @MainActor in progress = p }
                }
            }.value
            exportURL = result.json
            summary = result.summary
            status = "Listo: \(title)"
        } catch {
            status = "Error al procesar: \(error.localizedDescription)"
        }
        running = false
    }
}

/// Video elegido en Fotos, copiado a un archivo temporal propio.
struct PickedMovie: Transferable {
    let url: URL
    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(contentType: .movie) { SentTransferredFile($0.url) } importing: { received in
            Self(url: try ParityRunner.copyToTemp(received.file))
        }
    }
}

enum ParityRunner {
    struct Export: Encodable {
        let format = "lisa-parity-ios-v1"
        let video: String
        let width: Int
        let height: Int
        let nominalFPS: Float
        let landmarker = "MediaPipe Tasks HolisticLandmarker (iOS, modo video)"
        let options: [String: Double]
        /// Un arreglo de 226 valores por cuadro decodificado, en orden; ceros donde no hubo detección.
        let frames: [[Float]]
        let timestamps: [Double]
        let elapsedSeconds: Double
    }

    struct Candidate: Sendable {
        let index: Int
        let share: Double
    }

    struct Summary: Sendable {
        var frames = 0
        var processingFPS: Double = 0
        var poseFraction: Double = 0
        var handFraction: Double = 0
        var inferences = 0
        var idleWindows = 0
        /// Palabras aceptadas por la misma votación que la cámara, en orden.
        var words: [Int] = []
        /// Clases que más veces quedaron en primer lugar (fracción de ventanas analizadas).
        var topCandidates: [Candidate] = []
    }

    struct ProcessResult: Sendable {
        let json: URL
        let summary: Summary
    }

    static func copyToTemp(_ url: URL) throws -> URL {
        let dest = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString)
            .appendingPathExtension(url.pathExtension.isEmpty ? "mov" : url.pathExtension)
        try FileManager.default.copyItem(at: url, to: dest)
        return dest
    }

    /// Orientación de los cuadros según la rotación guardada en el video (los del teléfono vienen sin rotar).
    static func imageOrientation(for t: CGAffineTransform) -> UIImage.Orientation {
        let degrees = Int((atan2(Double(t.b), Double(t.a)) * 180 / .pi).rounded())
        switch (degrees + 360) % 360 {
        case 90: return .right
        case 180: return .down
        case 270: return .left
        default: return .up
        }
    }

    static func process(url: URL, modelPath: String, options: [String: Double],
                        contract: ModelContract, engine: any InferenceEngine,
                        progress: @escaping @Sendable (Double) -> Void) async throws -> ProcessResult {
        let asset = AVURLAsset(url: url)
        guard let track = try await asset.loadTracks(withMediaType: .video).first else {
            throw CocoaError(.fileReadCorruptFile)
        }
        let duration = try await asset.load(.duration).seconds
        let size = try await track.load(.naturalSize)
        let fps = try await track.load(.nominalFrameRate)
        let frameOrientation = imageOrientation(for: try await track.load(.preferredTransform))

        let reader = try AVAssetReader(asset: asset)
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA
        ])
        output.alwaysCopiesSampleData = false
        reader.add(output)
        guard reader.startReading() else { throw reader.error ?? CocoaError(.fileReadUnknown) }

        // Instancia propia en modo video: tiempos del archivo, no del reloj.
        let extractor = try HolisticExtractor(modelPath: modelPath, options: options)
        try await engine.warmUp()
        var pipeline = RecognitionPipeline(contract: contract)
        var summary = Summary()
        var topCounts: [Int: Int] = [:]
        var poseFrames = 0, handFrames = 0
        var frames: [[Float]] = [], times: [Double] = []
        let start = Date()
        while let sb = output.copyNextSampleBuffer() {
            guard let pb = CMSampleBufferGetImageBuffer(sb) else { continue }
            let t = CMSampleBufferGetPresentationTimeStamp(sb).seconds
            let analysis = extractor.analyze(pixelBuffer: pb, timestamp: t, orientation: frameOrientation)
            let values = analysis?.keypoints?.values ?? [Float](repeating: 0, count: KeypointLayout.featuresPerFrame)
            frames.append(values); times.append(t)

            if let analysis, let kp = analysis.keypoints {
                if kp.hasPose { poseFrames += 1 }
                if kp.hasLeftHand || kp.hasRightHand { handFrames += 1 }
                pipeline.imageAspect = analysis.observation.isLandscape ? 9.0 / 16.0 : 16.0 / 9.0
                let wasIdle = pipeline.isIdle
                switch pipeline.ingest(kp) {
                case .infer(let input):
                    let out = try await engine.predict(input)
                    summary.inferences += 1
                    if let top = out.top { topCounts[top.index, default: 0] += 1 }
                    if case .accepted(let i, _) = pipeline.handle(out) { summary.words.append(i) }
                case .episodeEnded(let d), .reset(let d):
                    if case .accepted(let i, _) = d { summary.words.append(i) }
                    if pipeline.isIdle && !wasIdle { summary.idleWindows += 1 }
                case .none:
                    break
                }
            }
            if frames.count % 15 == 0, duration > 0 { progress(min(1, t / duration)) }
        }
        if reader.status == .failed { throw reader.error ?? CocoaError(.fileReadUnknown) }

        let elapsed = Date().timeIntervalSince(start)
        summary.frames = frames.count
        summary.processingFPS = elapsed > 0 ? Double(frames.count) / elapsed : 0
        summary.poseFraction = frames.isEmpty ? 0 : Double(poseFrames) / Double(frames.count)
        summary.handFraction = frames.isEmpty ? 0 : Double(handFrames) / Double(frames.count)
        let total = Double(max(1, summary.inferences))
        summary.topCandidates = topCounts.sorted { $0.value > $1.value }.prefix(5)
            .map { Candidate(index: $0.key, share: Double($0.value) / total) }

        let export = Export(video: url.lastPathComponent, width: Int(size.width), height: Int(size.height),
                            nominalFPS: fps, options: options, frames: frames, timestamps: times,
                            elapsedSeconds: elapsed)
        let dest = FileManager.default.temporaryDirectory
            .appendingPathComponent(url.deletingPathExtension().lastPathComponent + "_ios_keypoints.json")
        try JSONEncoder().encode(export).write(to: dest)
        progress(1)
        return ProcessResult(json: dest, summary: summary)
    }
}
