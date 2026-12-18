import Foundation

/// Ventana deslizante de 30 cuadros en orden `oldest_first` (contrato §4).
/// Aplica la regla de admisión y los reinicios por ausencia prolongada.
public struct SequenceWindow: Sendable {
    public let capacity: Int
    public let stride: Int
    public let resetAfterNoHands: Int
    public let resetAfterNoPose: Int
    /// Si no es `nil`, la ventana se arma por TIEMPO: cuando el teléfono procesa menos cuadros por
    /// segundo que el entrenamiento (30), se toman los cuadros del último segundo y se remuestrean
    /// (vecino más cercano) a `capacity` cuadros. A 30 FPS reales el resultado es idéntico al de siempre.
    public let resampleFps: Double?

    private(set) var frames: [KeypointFrame] = []
    private var framesSinceLastEmit = 0
    private var consecutiveNoHands = 0
    private var consecutiveNoPose = 0

    public init(capacity: Int = 30, stride: Int = 2, resetAfterNoHands: Int = 15, resetAfterNoPose: Int = 15,
                resampleFps: Double? = nil) {
        self.capacity = capacity
        self.stride = stride
        self.resetAfterNoHands = resetAfterNoHands
        self.resetAfterNoPose = resetAfterNoPose
        self.resampleFps = resampleFps
    }

    public init(contract: ModelContract) {
        self.init(capacity: contract.sequence.windowFrames,
                  stride: contract.sequence.inferenceStrideFrames,
                  resetAfterNoHands: contract.sequence.resetRules.noHandsFrames,
                  resetAfterNoPose: contract.sequence.resetRules.noPoseFrames,
                  resampleFps: contract.sequence.resampleToTargetFps == true ? contract.sequence.targetFps : nil)
    }

    /// Mínimo de cuadros reales para remuestrear un segundo (≈10 FPS). Con menos, se espera.
    private var minFramesForResample: Int { max(2, capacity / 3) }
    /// Duración que cubre la ventana en el entrenamiento: 29 intervalos a 30 FPS.
    private var windowDuration: Double? { resampleFps.map { Double(capacity - 1) / $0 } }
    /// Tiempo que cubren los cuadros guardados.
    private var span: Double { (frames.last?.timestamp ?? 0) - (frames.first?.timestamp ?? 0) }
    private var maxBuffered: Int { resampleFps == nil ? capacity : capacity * 3 }

    public var count: Int { frames.count }
    public var isFull: Bool {
        if frames.count >= capacity { return true }
        guard let d = windowDuration else { return false }
        return frames.count >= minFramesForResample && span >= d - 0.5 / (resampleFps ?? 30)
    }
    public var fillFraction: Double {
        let byCount = Double(min(frames.count, capacity)) / Double(capacity)
        guard let d = windowDuration, d > 0 else { return byCount }
        return min(1, max(byCount, span / d))
    }

    public enum PushResult: Equatable, Sendable {
        case accepted
        case rejected
        case reset
        /// La ventana está llena y toca inferir según el paso (stride).
        case readyForInference
    }

    /// Agrega un cuadro. Un cuadro no admisible no se agrega ni se rellena (contrato).
    @discardableResult
    public mutating func push(_ frame: KeypointFrame) -> PushResult {
        consecutiveNoPose = frame.hasPose ? 0 : consecutiveNoPose + 1
        consecutiveNoHands = (frame.hasLeftHand || frame.hasRightHand) ? 0 : consecutiveNoHands + 1

        if consecutiveNoPose >= resetAfterNoPose || consecutiveNoHands >= resetAfterNoHands {
            let hadFrames = !frames.isEmpty
            reset()
            return hadFrames ? .reset : .rejected
        }
        guard frame.isAdmissible else { return .rejected }

        frames.append(frame)
        if frames.count > maxBuffered { frames.removeFirst(frames.count - maxBuffered) }
        // Al remuestrear solo interesa el último segundo (más un cuadro de margen).
        if let d = windowDuration {
            let cutoff = frame.timestamp - d - 1.0 / (resampleFps ?? 30)
            while frames.count > capacity, let first = frames.first, first.timestamp < cutoff { frames.removeFirst() }
        }
        guard isFull else { return .accepted }

        // Primera vez llena: inferir de inmediato. Después, cada `stride` cuadros admitidos.
        if !emittedOnce {
            emittedOnce = true
            framesSinceLastEmit = 0
            return .readyForInference
        }
        framesSinceLastEmit += 1
        if framesSinceLastEmit >= stride {
            framesSinceLastEmit = 0
            return .readyForInference
        }
        return .accepted
    }

    private var emittedOnce = false

    public mutating func reset() {
        frames.removeAll(keepingCapacity: true)
        framesSinceLastEmit = 0
        emittedOnce = false
        consecutiveNoHands = 0
        consecutiveNoPose = 0
    }

    /// Tensor plano [30 × 226] del más antiguo al más reciente.
    public func tensor() -> [Float]? {
        guard isFull else { return nil }
        var out = [Float]()
        out.reserveCapacity(capacity * KeypointLayout.featuresPerFrame)
        for f in selectedFrames() { out.append(contentsOf: f.values) }
        return out
    }

    /// Los `capacity` cuadros que van al modelo.
    /// - Sin remuestreo, o si los últimos 30 cuadros ya cubren ~1 s (FPS ≈ 30): esos 30 tal cual.
    /// - Si el teléfono va más lento: 30 instantes uniformes del último segundo, cada uno con el
    ///   cuadro real más cercano (sin interpolar: una mano no aparece "a medias").
    func selectedFrames() -> [KeypointFrame] {
        let lastN = Array(frames.suffix(capacity))
        guard let d = windowDuration, let fps = resampleFps, let end = frames.last?.timestamp else { return lastN }
        if lastN.count == capacity,
           (lastN.last!.timestamp - lastN.first!.timestamp) <= d + 1.5 / fps { return lastN }
        let start = end - d
        var out: [KeypointFrame] = []
        out.reserveCapacity(capacity)
        var j = 0
        for k in 0..<capacity {
            let t = start + Double(k) / fps
            while j + 1 < frames.count,
                  abs(frames[j + 1].timestamp - t) <= abs(frames[j].timestamp - t) { j += 1 }
            out.append(frames[j])
        }
        return out
    }
}
