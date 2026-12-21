import Foundation

/// Lo que se midió en una toma, para el control de calidad en el dispositivo
/// (antes de pedir la URL de subida) y para los metadatos de `POST /api/app/uploads`.
/// No hay video: lo que cuenta son los cuadros que MediaPipe procesó y que irán en el CSV.
public struct TakeMetrics: Equatable, Sendable {
    /// Del primer al último cuadro con puntos.
    public var durationMs: Int
    /// Cuadros que pasaron por MediaPipe: son las filas del CSV.
    public var analyzedFrames: Int
    /// Cuadros con pose.
    public var poseFrames: Int
    /// Cuadros con pose y al menos una mano (regla de admisión del entrenamiento).
    public var admissibleFrames: Int
    /// Cuadros en los que la figura de la guía NO estaba en verde (encuadre perdido).
    public var offFrameFrames: Int

    public init(durationMs: Int, analyzedFrames: Int, poseFrames: Int, admissibleFrames: Int, offFrameFrames: Int = 0) {
        self.durationMs = durationMs; self.analyzedFrames = analyzedFrames
        self.poseFrames = poseFrames; self.admissibleFrames = admissibleFrames; self.offFrameFrames = offFrameFrames
    }

    /// Cuadros con puntos por segundo (lo que llega al entrenamiento).
    public var fps: Double {
        guard durationMs > 0, analyzedFrames > 1 else { return 0 }
        return Double(analyzedFrames - 1) / (Double(durationMs) / 1000)
    }

    public var validFrameRatio: Double {
        analyzedFrames > 0 ? Double(admissibleFrames) / Double(analyzedFrames) : 0
    }

    var poseRatio: Double { analyzedFrames > 0 ? Double(poseFrames) / Double(analyzedFrames) : 0 }
}

/// Motivos para repetir una toma, con un mensaje concreto para quien signa.
public enum TakeProblem: Equatable, Sendable {
    case tooShort, tooLong, lowFrameRate, bodyNotVisible, handsNotVisible, rotated, leftFrame

    public var message: String {
        switch self {
        case .tooShort: return "La toma fue muy corta. Haz la seña completa, sin prisa."
        case .tooLong: return "La toma pasó de 4 segundos. Empieza la seña en cuanto termine la cuenta."
        case .lowFrameRate: return "El teléfono procesó muy pocos cuadros. Cierra otras apps y busca más luz."
        case .bodyNotVisible: return "No se vio bien tu cuerpo. Aléjate un poco para que se vean tu cabeza, hombros y cintura."
        case .handsNotVisible: return "No se vieron tus manos durante la seña. Súbelas un poco y mantenlas dentro del cuadro."
        case .rotated: return "El teléfono giró durante la toma. Déjalo fijo y vuelve a grabar."
        case .leftFrame: return "La figura dejó de estar en verde durante la seña. Quédate dentro de la silueta y vuelve a intentarlo."
        }
    }

    /// Mensaje según quién sostiene el teléfono. Trasera (predeterminada): habla a quien graba.
    /// Frontal: habla a quien signa y se graba sola.
    public func message(for camera: CameraPosition) -> String {
        guard camera == .back else { return message }
        switch self {
        case .tooShort: return "La toma fue muy corta. Pide a la persona que haga la seña completa, sin prisa."
        case .tooLong: return "La toma pasó de 4 segundos. La seña debe empezar en cuanto termine la cuenta."
        case .lowFrameRate: return message
        case .bodyNotVisible: return "No se vio bien el cuerpo. Aléjate un poco para que se vean la cabeza, los hombros y la cintura de quien signa."
        case .handsNotVisible: return "No se vieron las manos durante la seña. Pide que las suba un poco y que no salgan del cuadro."
        case .rotated: return "El teléfono giró durante la toma. Sostenlo fijo y vuelve a grabar."
        case .leftFrame: return "La figura dejó de estar en verde durante la seña. Mantén a la persona dentro de la silueta y vuelve a intentarlo."
        }
    }
}

public enum TakeQuality {
    /// Reglas de `contribution_contract.v1.json -> takes`, las mismas que valida el servidor.
    public static func problems(_ m: TakeMetrics, rules: ContributionRules = .v1) -> [TakeProblem] {
        var out: [TakeProblem] = []
        // La figura debe estar en verde TODA la toma (la guía ya tolera salidas de un instante).
        if m.offFrameFrames > 0 { out.append(.leftFrame) }
        if m.durationMs < rules.minDurationMs { out.append(.tooShort) }
        if m.durationMs > rules.maxDurationMs { out.append(.tooLong) }
        if m.fps < rules.minFps { out.append(.lowFrameRate) }
        if m.validFrameRatio < rules.minValidFrameRatio {
            // Sin cuerpo la causa es la distancia; con cuerpo pero sin manos, las manos.
            out.append(m.poseRatio < rules.minValidFrameRatio ? .bodyNotVisible : .handsNotVisible)
        }
        return out
    }
}

/// Decide cuándo detener la toma sola: al llegar al máximo, o cuando la persona ya signó
/// y luego baja las manos (o salen del cuadro) por un momento.
///
/// "Manos arriba" usa el mismo criterio que `SigningActivityGate`: una muñeca a menos de
/// `maxWristDepth` anchos de hombros por debajo de la línea de hombros.
public struct TakeAutoStop: Sendable {
    public var minSeconds: Double
    public var maxSeconds: Double
    /// Tiempo con las manos abajo, después de haber signado, para cortar.
    public var restSeconds: Double
    public var maxWristDepth: Float

    public private(set) var sawSigning = false
    private var restSince: Double?

    public init(minSeconds: Double = 0.8, maxSeconds: Double = 4.0, restSeconds: Double = 0.5, maxWristDepth: Float = 0.8) {
        self.minSeconds = minSeconds; self.maxSeconds = maxSeconds
        self.restSeconds = restSeconds; self.maxWristDepth = maxWristDepth
    }

    public init(rules: ContributionRules) {
        self.init(minSeconds: Double(rules.minDurationMs) / 1000, maxSeconds: Double(rules.maxDurationMs) / 1000)
    }

    /// Un cuadro durante la grabación. `elapsed` = segundos desde el inicio de la toma.
    /// Devuelve `true` cuando hay que detener.
    public mutating func update(values: [Float], elapsed: Double, imageAspect: Float) -> Bool {
        // Margen de un cuadro para no pasarnos del máximo que acepta el servidor.
        if elapsed >= maxSeconds - 0.05 { return true }
        let raised = Self.handsRaised(values, imageAspect: imageAspect, maxWristDepth: maxWristDepth)
        if raised {
            sawSigning = true
            restSince = nil
            return false
        }
        guard sawSigning else { return false }
        if restSince == nil { restSince = elapsed }
        return elapsed >= minSeconds && elapsed - (restSince ?? elapsed) >= restSeconds
    }

    /// Alguna muñeca en el espacio de signado. Sin hombros no se puede juzgar: cuenta como abajo.
    public static func handsRaised(_ v: [Float], imageAspect: Float, maxWristDepth: Float = 0.8) -> Bool {
        guard v.count == KeypointLayout.featuresPerFrame else { return false }
        let lx = v[44], ly = v[45], rx = v[48], ry = v[49]
        guard lx != 0 || ly != 0, rx != 0 || ry != 0 else { return false }
        let widthInY = abs(lx - rx) / max(imageAspect, 0.01)
        guard widthInY > 0 else { return false }
        let shoulderY = (ly + ry) / 2
        for offset in [KeypointLayout.leftHandOffset, KeypointLayout.rightHandOffset] {
            let x = v[offset], y = v[offset + 1]
            guard x != 0 || y != 0 else { continue }
            if (y - shoulderY) / widthInY < maxWristDepth { return true }
        }
        return false
    }
}
