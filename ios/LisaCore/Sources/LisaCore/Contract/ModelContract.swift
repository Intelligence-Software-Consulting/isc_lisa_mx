import Foundation

/// Subconjunto tipado de `contracts/model_contract.v1.json`.
/// Solo se decodifican los campos que usa la app; el resto del JSON se ignora
/// para que el contrato pueda crecer sin romper versiones anteriores.
public struct ModelContract: Decodable, Sendable, Equatable {
    public let contractVersion: String
    public let model: Model
    public let input: Input
    public let keypoints: Keypoints
    public let sequence: Sequence
    public let camera: Camera
    public let labels: LabelsInfo
    public let decision: Decision
    public let landmarker: Landmarker

    enum CodingKeys: String, CodingKey {
        case contractVersion = "contract_version"
        case model, input, keypoints, sequence, camera, labels, decision, landmarker
    }

    public struct Landmarker: Decodable, Sendable, Equatable {
        public let minDetectionConfidence: Double
        public let minTrackingConfidence: Double
        /// Solo las opciones numéricas de `mobile_options` (umbrales de MediaPipe Tasks).
        public let mobileOptions: [String: Double]

        enum CodingKeys: String, CodingKey {
            case minDetectionConfidence = "min_detection_confidence"
            case minTrackingConfidence = "min_tracking_confidence"
            case mobileOptions = "mobile_options"
        }

        struct AnyKey: CodingKey {
            var stringValue: String; var intValue: Int? { nil }
            init?(stringValue: String) { self.stringValue = stringValue }
            init?(intValue: Int) { nil }
        }

        public init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            minDetectionConfidence = try c.decode(Double.self, forKey: .minDetectionConfidence)
            minTrackingConfidence = try c.decode(Double.self, forKey: .minTrackingConfidence)
            var opts: [String: Double] = [:]
            if c.contains(.mobileOptions) {
                let m = try c.nestedContainer(keyedBy: AnyKey.self, forKey: .mobileOptions)
                for k in m.allKeys { if let v = try? m.decode(Double.self, forKey: k) { opts[k.stringValue] = v } }
            }
            mobileOptions = opts
        }
    }

    public struct LabelsInfo: Decodable, Sendable, Equatable {
        public let count: Int
        public let file: String
    }

    public struct Model: Decodable, Sendable, Equatable {
        public let id: String
        public let sha256: String
    }

    public struct Input: Decodable, Sendable, Equatable {
        public let shape: [Int]
        public let dtype: String
    }

    public struct Keypoints: Decodable, Sendable, Equatable {
        public let featuresPerFrame: Int
        public let blocks: [Block]
        public let missingBlockFill: String

        enum CodingKeys: String, CodingKey {
            case featuresPerFrame = "features_per_frame"
            case blocks
            case missingBlockFill = "missing_block_fill"
        }

        public struct Block: Decodable, Sendable, Equatable {
            public let name: String
            public let offset: Int
            public let length: Int
            public let landmarks: Int
            public let valuesPerLandmark: Int

            enum CodingKeys: String, CodingKey {
                case name, offset, length, landmarks
                case valuesPerLandmark = "values_per_landmark"
            }
        }
    }

    public struct Sequence: Decodable, Sendable, Equatable {
        public let windowFrames: Int
        public let temporalOrder: String
        public let targetFps: Double
        public let fpsTolerance: Double
        public let inferenceStrideFrames: Int
        public let resetRules: ResetRules
        /// 17-dic-2026: armar la ventana por tiempo y remuestrear a `target_fps` cuando el dispositivo va más lento.
        public let resampleToTargetFps: Bool?

        enum CodingKeys: String, CodingKey {
            case windowFrames = "window_frames"
            case temporalOrder = "temporal_order"
            case targetFps = "target_fps"
            case fpsTolerance = "fps_tolerance"
            case inferenceStrideFrames = "inference_stride_frames"
            case resetRules = "reset_rules"
            case resampleToTargetFps = "resample_to_target_fps"
        }

        public struct ResetRules: Decodable, Sendable, Equatable {
            public let noHandsFrames: Int
            public let noPoseFrames: Int

            enum CodingKeys: String, CodingKey {
                case noHandsFrames = "no_hands_frames"
                case noPoseFrames = "no_pose_frames"
            }
        }
    }

    public struct Camera: Decodable, Sendable, Equatable {
        public let mirrorModelInput: Bool
        public let mirrorPreview: Bool
        public let aspectRatio: String
        public let orientation: String
        public let framingReference: FramingReference

        enum CodingKeys: String, CodingKey {
            case mirrorModelInput = "mirror_model_input"
            case mirrorPreview = "mirror_preview"
            case aspectRatio = "aspect_ratio"
            case orientation
            case framingReference = "framing_reference"
        }

        /// Percentiles p5/p50/p95 del conjunto de entrenamiento.
        public struct FramingReference: Decodable, Sendable, Equatable {
            public let nose: XY
            public let rightShoulder: XY
            public let leftShoulder: XY
            public let hipsY: [Double]
            public let shoulderWidthX: [Double]

            enum CodingKeys: String, CodingKey {
                case nose
                case rightShoulder = "right_shoulder_12"
                case leftShoulder = "left_shoulder_11"
                case hipsY = "hips_23_24_y"
                case shoulderWidthX = "shoulder_width_x"
            }

            public struct XY: Decodable, Sendable, Equatable {
                public let x: [Double]
                public let y: [Double]
            }
        }
    }

    public struct Decision: Decodable, Sendable, Equatable {
        public let acceptThreshold: Double
        public let logThreshold: Double
        public let voteWindow: Int
        public let dedupeConsecutive: Bool
        public let maxVisibleTokens: Int
        /// 22-dic-2026: regla de racha estable y cierre de episodio (ver `DecisionPolicy`).
        public let minRunSeconds: Double?
        public let minEpisodeVotes: Int?
        public let episodeMargin: Double?

        enum CodingKeys: String, CodingKey {
            case minRunSeconds = "min_run_seconds"
            case minEpisodeVotes = "min_episode_votes"
            case episodeMargin = "episode_margin"
            case acceptThreshold = "accept_threshold"
            case logThreshold = "log_threshold"
            case voteWindow = "vote_window"
            case dedupeConsecutive = "dedupe_consecutive"
            case maxVisibleTokens = "max_visible_tokens"
        }
    }
}

public extension ModelContract {
    static func load(from data: Data) throws -> ModelContract {
        try JSONDecoder().decode(ModelContract.self, from: data)
    }

    /// Valida las invariantes de las que depende el pipeline. Lanza si el contrato
    /// no coincide con lo que este código sabe ensamblar.
    func validate() throws {
        func fail(_ m: String) -> ContractError { ContractError.invalid(m) }
        guard keypoints.featuresPerFrame == KeypointLayout.featuresPerFrame else {
            throw fail("features_per_frame = \(keypoints.featuresPerFrame), se esperaba \(KeypointLayout.featuresPerFrame)")
        }
        let names = keypoints.blocks.map(\.name)
        guard names == ["pose", "left_hand", "right_hand"] else {
            throw fail("orden de bloques \(names), se esperaba pose|left_hand|right_hand")
        }
        var expectedOffset = 0
        for b in keypoints.blocks {
            guard b.offset == expectedOffset, b.length == b.landmarks * b.valuesPerLandmark else {
                throw fail("bloque \(b.name) con offset/longitud inconsistentes")
            }
            expectedOffset += b.length
        }
        guard expectedOffset == keypoints.featuresPerFrame else { throw fail("la suma de bloques no es 226") }
        guard input.shape == [1, sequence.windowFrames, keypoints.featuresPerFrame] else {
            throw fail("input.shape \(input.shape) no coincide con la ventana")
        }
        guard sequence.temporalOrder == "oldest_first" else {
            throw fail("temporal_order \(sequence.temporalOrder) no soportado")
        }
        guard keypoints.missingBlockFill == "zeros" else { throw fail("missing_block_fill no soportado") }
    }
}

public enum ContractError: Error, Equatable, CustomStringConvertible {
    case invalid(String)
    public var description: String {
        switch self { case .invalid(let m): return "Contrato inválido: \(m)" }
    }
}
