import Foundation

/// Paso hacia adelante de la LSTM 64-128 v46, idéntico a Keras 2.13:
/// BatchNorm (inferencia) → LSTM(64, secuencia) → LSTM(128) → Dense64 relu → Dense32 relu → Dense150 softmax.
/// El Dropout no actúa en inferencia. Son ~5 M multiplicaciones por ventana, unos milisegundos en un iPhone.
public struct NativeLSTMModel: Sendable {
    public static let frames = 30
    public static let features = 226
    public static let classes = 150

    // BatchNorm plegado en escala y desplazamiento: y = x * scale + shift
    private let bnScale: [Float]
    private let bnShift: [Float]
    private let l1k: [Float], l1r: [Float], l1b: [Float]
    private let l2k: [Float], l2r: [Float], l2b: [Float]
    private let d1k: [Float], d1b: [Float]
    private let d2k: [Float], d2b: [Float]
    private let d3k: [Float], d3b: [Float]

    public init(weights w: LSTMWeights) {
        let eps = w.manifest.bnEpsilon
        let gamma = w["bn.gamma"], beta = w["bn.beta"], mean = w["bn.moving_mean"], variance = w["bn.moving_variance"]
        var scale = [Float](repeating: 0, count: Self.features), shift = scale
        for i in 0..<Self.features {
            scale[i] = gamma[i] / (variance[i] + eps).squareRoot()
            shift[i] = beta[i] - mean[i] * scale[i]
        }
        bnScale = scale; bnShift = shift
        l1k = w["lstm1.kernel"]; l1r = w["lstm1.recurrent"]; l1b = w["lstm1.bias"]
        l2k = w["lstm2.kernel"]; l2r = w["lstm2.recurrent"]; l2b = w["lstm2.bias"]
        d1k = w["dense1.kernel"]; d1b = w["dense1.bias"]
        d2k = w["dense2.kernel"]; d2b = w["dense2.bias"]
        d3k = w["dense3.kernel"]; d3b = w["dense3.bias"]
    }

    /// - Parameter input: 30 × 226 valores, del cuadro más antiguo al más reciente.
    /// - Returns: 150 probabilidades en el orden de `labels.v1.json`.
    public func predict(_ input: [Float]) -> [Float] {
        precondition(input.count == Self.frames * Self.features, "entrada de \(input.count) valores")

        // 1. BatchNormalization
        var x = input
        for t in 0..<Self.frames {
            let o = t * Self.features
            for i in 0..<Self.features { x[o + i] = x[o + i] * bnScale[i] + bnShift[i] }
        }
        // 2. LSTM(64) devolviendo la secuencia, 3. LSTM(128) devolviendo el último estado
        let seq1 = Self.lstm(x, steps: Self.frames, inDim: Self.features, units: 64,
                             kernel: l1k, recurrent: l1r, bias: l1b, returnSequences: true)
        let h2 = Self.lstm(seq1, steps: Self.frames, inDim: 64, units: 128,
                           kernel: l2k, recurrent: l2r, bias: l2b, returnSequences: false)
        // 4. Densas
        let a1 = Self.dense(h2, kernel: d1k, bias: d1b, outDim: 64).map { max(0, $0) }
        let a2 = Self.dense(a1, kernel: d2k, bias: d2b, outDim: 32).map { max(0, $0) }
        return Self.softmax(Self.dense(a2, kernel: d3k, bias: d3b, outDim: Self.classes))
    }

    static func dense(_ x: [Float], kernel: [Float], bias: [Float], outDim: Int) -> [Float] {
        var y = bias
        kernel.withUnsafeBufferPointer { k in
            for i in 0..<x.count {
                let xi = x[i]
                if xi == 0 { continue }
                let row = i * outDim
                for j in 0..<outDim { y[j] += xi * k[row + j] }
            }
        }
        return y
    }

    static func lstm(_ x: [Float], steps: Int, inDim: Int, units: Int,
                     kernel: [Float], recurrent: [Float], bias: [Float], returnSequences: Bool) -> [Float] {
        let g = 4 * units
        var h = [Float](repeating: 0, count: units)
        var c = [Float](repeating: 0, count: units)
        var out = [Float]()
        if returnSequences { out.reserveCapacity(steps * units) }
        var z = [Float](repeating: 0, count: g)

        kernel.withUnsafeBufferPointer { k in
            recurrent.withUnsafeBufferPointer { r in
                for t in 0..<steps {
                    for j in 0..<g { z[j] = bias[j] }
                    let xo = t * inDim
                    for i in 0..<inDim {
                        let xi = x[xo + i]
                        if xi == 0 { continue }
                        let row = i * g
                        for j in 0..<g { z[j] += xi * k[row + j] }
                    }
                    for i in 0..<units {
                        let hi = h[i]
                        if hi == 0 { continue }
                        let row = i * g
                        for j in 0..<g { z[j] += hi * r[row + j] }
                    }
                    // Compuertas de Keras: i, f, c, o
                    for u in 0..<units {
                        let ig = sigmoid(z[u])
                        let fg = sigmoid(z[units + u])
                        let cc = tanhf(z[2 * units + u])
                        let og = sigmoid(z[3 * units + u])
                        c[u] = fg * c[u] + ig * cc
                        h[u] = og * tanhf(c[u])
                    }
                    if returnSequences { out.append(contentsOf: h) }
                }
            }
        }
        return returnSequences ? out : h
    }

    @inline(__always) static func sigmoid(_ v: Float) -> Float { 1 / (1 + expf(-v)) }

    static func softmax(_ z: [Float]) -> [Float] {
        let m = z.max() ?? 0
        let e = z.map { expf($0 - m) }
        let s = e.reduce(0, +)
        return e.map { $0 / s }
    }
}

/// Motor real en el dispositivo: sin red, sin Core ML, verificable valor por valor contra Keras.
public actor NativeLSTMEngine: InferenceEngine {
    public nonisolated let descriptor: EngineDescriptor
    private let model: NativeLSTMModel
    private let preprocessing: WindowNormalization.Kind

    public init(weights: LSTMWeights) {
        self.model = NativeLSTMModel(weights: weights)
        self.preprocessing = WindowNormalization.Kind(manifestValue: weights.manifest.preprocessing)
        self.descriptor = EngineDescriptor(kind: .native, modelId: weights.manifest.modelId,
                                           classCount: NativeLSTMModel.classes)
    }

    public func warmUp() async throws {
        _ = model.predict([Float](repeating: 0, count: NativeLSTMModel.frames * NativeLSTMModel.features))
    }

    public func predict(_ input: ModelInput) async throws -> ModelOutput {
        try Task.checkCancellation()
        guard input.frames == NativeLSTMModel.frames, input.features == NativeLSTMModel.features else {
            throw InferenceError.badInputShape(expected: NativeLSTMModel.frames * NativeLSTMModel.features,
                                               got: input.values.count)
        }
        let start = Date()
        let values = preprocessing == .none ? input.values
            : WindowNormalization.apply(preprocessing, input.values, imageAspect: input.imageAspect)
        let probs = model.predict(values)
        return ModelOutput(probabilities: probs, latency: Date().timeIntervalSince(start))
    }
}
