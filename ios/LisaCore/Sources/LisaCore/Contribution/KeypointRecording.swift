import Foundation

/// Puntos de una toma de contribución. Es lo ÚNICO que sale del teléfono: la app no graba ni
/// sube video. MediaPipe procesa cada cuadro en el dispositivo y aquí se guardan solo los puntos.
///
/// Se sube como CSV con el formato exacto de la tesis (`LSM_DATA_02_TOTAL_CSV`), así entra
/// directo al mismo preprocesamiento del entrenamiento original:
///   - sin encabezado, una fila por cuadro analizado, 230 columnas;
///   - `VIDEO_SAMPLE` (número de toma), `CLASSIFICATION` (palabra o id de propuesta),
///     `FRAME` (índice del cuadro, desde 0), `TIMESTAMP` (ms desde el inicio de la toma);
///   - 226 valores en el orden de COLUMNAS de la tesis: RH63 | LH63 | POSE100
///     (el modelo usa POSE | LH | RH; la conversión es la de `extract_keypoints_lsm_from_csv`);
///   - imagen SIN espejo, coordenadas crudas de MediaPipe, bloque ausente = ceros.
///
/// Los metadatos técnicos (FPS, tamaño de imagen, cámara, dispositivo) viajan en
/// `UploadRequest` y el servidor los guarda junto al CSV. Nada identifica a la persona:
/// el archivo se nombra con su código de contribuyente (S-XXXXX), y el formato no lleva
/// puntos de la cara (solo nariz, ojos, orejas y boca de la pose, como la tesis).
public struct KeypointRecording: Sendable, Equatable {
    public static let csvColumns = 4 + KeypointLayout.featuresPerFrame // 230

    /// Cuadros en el orden del modelo (POSE | LH | RH), para la revisión en pantalla.
    public var frames: [[Float]]
    /// Milisegundos desde el primer cuadro de la toma.
    public var timestampsMs: [Double]
    /// Pose y al menos una mano.
    public var valid: [Bool]
    public var take: Int
    public var classification: String

    public init(frames: [KeypointFrame], startTime: TimeInterval, take: Int, classification: String) {
        self.frames = frames.map(\.values)
        self.valid = frames.map(\.isAdmissible)
        self.timestampsMs = frames.map { (($0.timestamp - startTime) * 10_000).rounded() / 10 }
        self.take = take
        self.classification = classification
    }

    /// Valor con 6 decimales (como mucho), sin ceros sobrantes: "0.0" para los bloques ausentes,
    /// igual que la tesis.
    static func format(_ v: Double) -> String {
        guard v.isFinite, v != 0 else { return "0.0" }
        var s = String(format: "%.6f", v)
        while s.hasSuffix("0") { s.removeLast() }
        if s.hasSuffix(".") { s += "0" }
        return s == "-0.0" ? "0.0" : s
    }

    /// Una fila de 226 en el orden de columnas de la tesis (RH | LH | POSE).
    static func thesisColumns(_ v: [Float]) -> ArraySlice<Float> {
        let rh = v[KeypointLayout.rightHandOffset..<KeypointLayout.rightHandOffset + KeypointLayout.handLength]
        let lh = v[KeypointLayout.leftHandOffset..<KeypointLayout.leftHandOffset + KeypointLayout.handLength]
        let pose = v[KeypointLayout.poseOffset..<KeypointLayout.poseOffset + KeypointLayout.poseLength]
        return ArraySlice(Array(rh) + Array(lh) + Array(pose))
    }

    /// Inverso de `thesisColumns`: de RH | LH | POSE al orden del modelo POSE | LH | RH.
    public static func modelOrder(fromThesisColumns c: [Float]) -> [Float] {
        precondition(c.count == KeypointLayout.featuresPerFrame)
        let h = KeypointLayout.handLength
        return Array(c[(2 * h)...]) + Array(c[h..<(2 * h)]) + Array(c[0..<h])
    }

    public func csv() -> String {
        // La palabra va sin comas ni saltos (los ids del vocabulario y de propuestas ya lo cumplen).
        let label = classification.replacingOccurrences(of: ",", with: "_").replacingOccurrences(of: "\n", with: "_")
        var out = ""
        out.reserveCapacity(frames.count * 2_400)
        for (i, f) in frames.enumerated() {
            out += "\(take),\(label),\(i),\(Self.format(timestampsMs[i]))"
            for v in Self.thesisColumns(f) { out += ","; out += Self.format(Double(v)) }
            out += "\n"
        }
        return out
    }

    public func csvData() -> Data { Data(csv().utf8) }
}
