import Foundation
#if canImport(CryptoKit)
import CryptoKit
#endif

/// Pesos de la LSTM 64-128 v46 exportados por `ml/scripts/export_weights.py`
/// (float32 little-endian, fila mayor, compuertas de Keras en orden i, f, c, o).
public struct LSTMWeights: Sendable {
    public struct Manifest: Decodable, Sendable {
        public let format: String
        public let modelId: String
        public let sourceH5Sha256: String
        public let bnEpsilon: Float
        public let totalFloats: Int
        public let weightsSha256: String
        public let tensors: [Tensor]
        /// Preprocesamiento que espera el modelo: `nil`/"none" (coordenadas crudas, v46)
        /// o "window_norm_v2" (ver `WindowNormalization`).
        public let preprocessing: String?

        enum CodingKeys: String, CodingKey {
            case format, tensors, preprocessing
            case modelId = "model_id"
            case sourceH5Sha256 = "source_h5_sha256"
            case bnEpsilon = "bn_epsilon"
            case totalFloats = "total_floats"
            case weightsSha256 = "weights_sha256"
        }

        public struct Tensor: Decodable, Sendable {
            public let name: String
            public let shape: [Int]
            public let offset: Int
            public let count: Int
        }
    }

    public let manifest: Manifest
    private let tensors: [String: [Float]]

    /// Formas que espera el motor; cualquier diferencia es un error de empaquetado.
    static let expectedShapes: [String: [Int]] = [
        "bn.gamma": [226], "bn.beta": [226], "bn.moving_mean": [226], "bn.moving_variance": [226],
        "lstm1.kernel": [226, 256], "lstm1.recurrent": [64, 256], "lstm1.bias": [256],
        "lstm2.kernel": [64, 512], "lstm2.recurrent": [128, 512], "lstm2.bias": [512],
        "dense1.kernel": [128, 64], "dense1.bias": [64],
        "dense2.kernel": [64, 32], "dense2.bias": [32],
        "dense3.kernel": [32, 150], "dense3.bias": [150],
    ]

    public init(manifestData: Data, weightsData: Data, expectedSourceSha256: String? = nil) throws {
        let manifest = try JSONDecoder().decode(Manifest.self, from: manifestData)
        guard manifest.format == "lisa-weights-v1" else { throw WeightsError.unsupportedFormat(manifest.format) }
        if let expected = expectedSourceSha256, expected != manifest.sourceH5Sha256 {
            throw WeightsError.wrongModel(expected: expected, got: manifest.sourceH5Sha256)
        }
        guard weightsData.count == manifest.totalFloats * 4 else {
            throw WeightsError.sizeMismatch(expected: manifest.totalFloats * 4, got: weightsData.count)
        }
        #if canImport(CryptoKit)
        let digest = SHA256.hash(data: weightsData).map { String(format: "%02x", $0) }.joined()
        guard digest == manifest.weightsSha256 else { throw WeightsError.checksumMismatch }
        #endif

        var floats = [Float](repeating: 0, count: manifest.totalFloats)
        floats.withUnsafeMutableBytes { dst in
            weightsData.withUnsafeBytes { src in dst.copyMemory(from: src) }
        }
        #if _endian(big)
        floats = floats.map { Float(bitPattern: UInt32(littleEndian: $0.bitPattern)) }
        #endif

        var map: [String: [Float]] = [:]
        for t in manifest.tensors {
            guard let shape = Self.expectedShapes[t.name], shape == t.shape,
                  t.count == shape.reduce(1, *), t.offset + t.count <= floats.count else {
                throw WeightsError.badTensor(t.name)
            }
            map[t.name] = Array(floats[t.offset ..< t.offset + t.count])
        }
        guard Set(map.keys) == Set(Self.expectedShapes.keys) else {
            throw WeightsError.badTensor(Set(Self.expectedShapes.keys).subtracting(map.keys).sorted().joined(separator: ","))
        }
        self.manifest = manifest
        self.tensors = map
    }

    public subscript(_ name: String) -> [Float] { tensors[name]! }
}

public enum WeightsError: Error, Equatable {
    case unsupportedFormat(String)
    case wrongModel(expected: String, got: String)
    case sizeMismatch(expected: Int, got: Int)
    case checksumMismatch
    case badTensor(String)
}
