import Foundation

/// Entrada del modelo: 30 × 226 float32, del cuadro más antiguo al más reciente.
public struct ModelInput: Sendable, Equatable {
    public let frames: Int
    public let features: Int
    public let values: [Float]
    /// Alto/ancho de la imagen de donde salieron los puntos (9/16 en horizontal, 16/9 en vertical).
    /// Solo lo usan los modelos con normalización por ventana.
    public let imageAspect: Float

    public init(frames: Int = 30, features: Int = KeypointLayout.featuresPerFrame, values: [Float],
                imageAspect: Float = 9.0 / 16.0) throws {
        guard values.count == frames * features else {
            throw InferenceError.badInputShape(expected: frames * features, got: values.count)
        }
        self.frames = frames; self.features = features; self.values = values; self.imageAspect = imageAspect
    }

    public func with(imageAspect: Float) -> ModelInput {
        (try? ModelInput(frames: frames, features: features, values: values, imageAspect: imageAspect)) ?? self
    }
}

/// Salida cruda: probabilidades softmax en el orden de `labels.v1.json`.
public struct ModelOutput: Sendable, Equatable {
    public let probabilities: [Float]
    public let latency: TimeInterval

    public init(probabilities: [Float], latency: TimeInterval) {
        self.probabilities = probabilities; self.latency = latency
    }

    public var top: (index: Int, probability: Float)? {
        guard let (i, p) = probabilities.enumerated().max(by: { $0.element < $1.element }) else { return nil }
        return (i, p)
    }
}

public struct EngineDescriptor: Sendable, Equatable {
    public enum Kind: String, Sendable { case simulated, native, coreML, remote }
    public let kind: Kind
    public let modelId: String
    public let classCount: Int
    public init(kind: Kind, modelId: String, classCount: Int) {
        self.kind = kind; self.modelId = modelId; self.classCount = classCount
    }
}

/// Frontera única entre la app y cualquier motor (Core ML en el hito 5, FastAPI como alternativa).
public protocol InferenceEngine: Sendable {
    var descriptor: EngineDescriptor { get }
    func warmUp() async throws
    func predict(_ input: ModelInput) async throws -> ModelOutput
}

public enum InferenceError: Error, Equatable {
    case badInputShape(expected: Int, got: Int)
    case notReady
    case cancelled
}
