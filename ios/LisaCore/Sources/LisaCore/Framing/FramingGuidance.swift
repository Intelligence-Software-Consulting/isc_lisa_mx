import Foundation

/// `contracts/framing_guidance.v1.json`: umbrales, tiempos y mensajes de la guía de encuadre.
/// Es independiente de la plataforma para que Android use exactamente las mismas reglas.
public struct FramingGuidance: Decodable, Sendable, Equatable {
    public let contractVersion: String
    public let orientation: Orientation
    public let timing: Timing
    public let thresholds: Thresholds
    public let issues: [IssueSpec]
    public let states: States
    public let portrait: Portrait

    enum CodingKeys: String, CodingKey {
        case contractVersion = "contract_version"
        case orientation, timing, thresholds, issues, states, portrait
    }

    public struct Orientation: Decodable, Sendable, Equatable {
        public let preferred: String
        public let allowPortrait: Bool
        public let portraitWarningEs: String
        enum CodingKeys: String, CodingKey {
            case preferred
            case allowPortrait = "allow_portrait"
            case portraitWarningEs = "portrait_warning_es"
        }
    }

    /// Encuadre en vertical. No hay datos de entrenamiento en vertical: la geometría se deriva
    /// de las proporciones corporales de las medianas horizontales.
    public struct Portrait: Decodable, Sendable, Equatable {
        public let geometry: Geometry
        public let thresholds: PositionThresholds

        public struct Geometry: Decodable, Sendable, Equatable {
            public let noseX: Double, noseY: Double
            public let rightShoulderX: Double, leftShoulderX: Double
            public let shoulderY: Double, hipsY: Double
            enum CodingKeys: String, CodingKey {
                case noseX = "nose_x", noseY = "nose_y"
                case rightShoulderX = "right_shoulder_x", leftShoulderX = "left_shoulder_x"
                case shoulderY = "shoulder_y", hipsY = "hips_y"
            }
        }
    }

    /// Rangos de posición que dependen de la orientación.
    public struct PositionThresholds: Decodable, Sendable, Equatable {
        public let shoulderWidthX: Range
        public let shoulderCenterX: Range
        public let noseY: Range
        public init(shoulderWidthX: Range, shoulderCenterX: Range, noseY: Range) {
            self.shoulderWidthX = shoulderWidthX; self.shoulderCenterX = shoulderCenterX; self.noseY = noseY
        }
        enum CodingKeys: String, CodingKey {
            case shoulderWidthX = "shoulder_width_x"
            case shoulderCenterX = "shoulder_center_x"
            case noseY = "nose_y"
        }
    }

    public struct Timing: Decodable, Sendable, Equatable {
        public let stableSecondsToReady: Double
        public let leaveReadyAfterSeconds: Double
        public let messageMinHoldSeconds: Double
        public let announcementMinIntervalSeconds: Double
        enum CodingKeys: String, CodingKey {
            case stableSecondsToReady = "stable_seconds_to_ready"
            case leaveReadyAfterSeconds = "leave_ready_after_seconds"
            case messageMinHoldSeconds = "message_min_hold_seconds"
            case announcementMinIntervalSeconds = "announcement_min_interval_seconds"
        }
    }

    public struct Range: Decodable, Sendable, Equatable {
        public let min: Double
        public let max: Double
        public init(min: Double, max: Double) { self.min = min; self.max = max }
    }

    public struct Thresholds: Decodable, Sendable, Equatable {
        // Rangos de posición en horizontal; los de vertical están en `portrait.thresholds`.
        public let shoulderWidthX: Range
        public let shoulderCenterX: Range
        public let noseY: Range
        public let minJointConfidence: Double
        public let minHandsVisible: Int
        public let minMeanLuma: Double
        public let maxTorsoSpeedPerSecond: Double
        enum CodingKeys: String, CodingKey {
            case shoulderWidthX = "shoulder_width_x"
            case shoulderCenterX = "shoulder_center_x"
            case noseY = "nose_y"
            case minJointConfidence = "min_joint_confidence"
            case minHandsVisible = "min_hands_visible"
            case minMeanLuma = "min_mean_luma"
            case maxTorsoSpeedPerSecond = "max_torso_speed_per_second"
        }
    }

    public struct IssueSpec: Decodable, Sendable, Equatable {
        public let id: String
        public let priority: Int
        /// Para la persona que signa (cámara frontal).
        public let messageEs: String
        /// Para quien sostiene el iPhone (cámara trasera, modo intérprete).
        public let messageBackEs: String
        enum CodingKeys: String, CodingKey {
            case id, priority
            case messageEs = "message_es"
            case messageBackEs = "message_back_es"
        }
    }

    public struct StateSpec: Decodable, Sendable, Equatable {
        public let messageEs: String?
        public let silhouette: String
        enum CodingKeys: String, CodingKey { case messageEs = "message_es"; case silhouette }
    }

    public struct States: Decodable, Sendable, Equatable {
        public let searching: StateSpec
        public let stabilizing: StateSpec
        public let ready: StateSpec
    }

    public static func load(from data: Data) throws -> FramingGuidance {
        let g = try JSONDecoder().decode(FramingGuidance.self, from: data)
        let known = Set(FramingIssue.allCases.map(\.rawValue))
        let declared = Set(g.issues.map(\.id))
        guard known == declared else {
            throw ContractError.invalid("framing_guidance: issues \(declared.symmetricDifference(known)) no coinciden con el código")
        }
        return g
    }

    /// Rangos de posición para la orientación de la imagen.
    public func positionThresholds(landscape: Bool) -> PositionThresholds {
        landscape
            ? PositionThresholds(shoulderWidthX: thresholds.shoulderWidthX,
                                 shoulderCenterX: thresholds.shoulderCenterX,
                                 noseY: thresholds.noseY)
            : portrait.thresholds
    }

    public func message(for issue: FramingIssue, camera: CameraPosition = .back) -> String {
        guard let spec = issues.first(where: { $0.id == issue.rawValue }) else { return issue.rawValue }
        return camera == .back ? spec.messageBackEs : spec.messageEs
    }

    public func priority(of issue: FramingIssue) -> Int {
        issues.first { $0.id == issue.rawValue }?.priority ?? Int.max
    }
}

/// Cámara en uso. Trasera = modo intérprete (predeterminado); frontal = práctica personal.
public enum CameraPosition: String, Sendable, CaseIterable {
    case back, front
}

/// Problemas de encuadre. El valor crudo es el `id` del contrato.
public enum FramingIssue: String, CaseIterable, Sendable {
    case rotateDevice = "rotate_device"
    case lowLight = "low_light"
    case noPerson = "no_person"
    case tooClose = "too_close"
    case tooFar = "too_far"
    case moveLeft = "move_left"
    case moveRight = "move_right"
    case raisePhone = "raise_phone"
    case lowerPhone = "lower_phone"
    case centerFace = "center_face"
    case showHands = "show_hands"
    case holdSteady = "hold_steady"
}
