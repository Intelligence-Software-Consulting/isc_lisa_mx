import Foundation

/// Normalización por ventana de los modelos re-entrenados (16-dic-2026). Réplica exacta de
/// `ml/scripts/retrain/norm.py` (`normalize` + `v2_from_norm`); Android debe replicarla igual.
///
/// 1. Centro = mediana (en los cuadros con pose) del punto medio de los hombros (11, 12).
///    Escala = mediana del ancho de hombros medido con la relación de aspecto (mínimo 0.05).
/// 2. x' = (x − cx)/w, y' = (y − cy)·aspect/w, z' = z/w, en pose y manos; los bloques ausentes siguen en 0.
/// 3. v2: visibility de la pose = 1; cada mano = muñeca (en coords del cuerpo) + dedos relativos a la
///    muñeca, divididos por |muñeca − base del dedo medio| (mínimo 0.001) y multiplicados por 0.25.
public enum WindowNormalization {
    public enum Kind: Sendable, Equatable {
        case none, v2
        public init(manifestValue: String?) {
            self = manifestValue == "window_norm_v2" ? .v2 : .none
        }
    }

    static let frames = 30, features = 226

    public static func apply(_ kind: Kind, _ input: [Float], imageAspect aspect: Float) -> [Float] {
        guard kind == .v2, input.count == frames * features else { return input }
        var x = input
        func present(_ f: Int, _ off: Int, _ len: Int) -> Bool {
            let b = f * features + off
            for i in b..<(b + len) where x[i] != 0 { return true }
            return false
        }
        var cxs: [Float] = [], cys: [Float] = [], ws: [Float] = []
        var poseOK = [Bool](repeating: false, count: frames)
        for f in 0..<frames {
            let b = f * features
            poseOK[f] = present(f, 0, 100)
            guard poseOK[f] else { continue }
            let lx = x[b + 44], ly = x[b + 45], rx = x[b + 48], ry = x[b + 49]
            cxs.append((lx + rx) / 2); cys.append((ly + ry) / 2)
            ws.append(((lx - rx) * (lx - rx) + ((ly - ry) * aspect) * ((ly - ry) * aspect)).squareRoot())
        }
        let cx = cxs.isEmpty ? 0.5 : median(cxs)
        let cy = cys.isEmpty ? 0.5 : median(cys)
        let w = ws.isEmpty ? 0.18 : max(median(ws), 0.05)

        for f in 0..<frames {
            let b = f * features
            let lOK = present(f, 100, 63), rOK = present(f, 163, 63)
            if poseOK[f] {
                for j in 0..<25 {
                    let i = b + j * 4
                    x[i] = (x[i] - cx) / w
                    x[i + 1] = (x[i + 1] - cy) * aspect / w
                    x[i + 2] = x[i + 2] / w
                    x[i + 3] = 1 // v2: visibility fija
                }
            }
            for (off, ok) in [(100, lOK), (163, rOK)] where ok {
                for j in 0..<21 {
                    let i = b + off + j * 3
                    x[i] = (x[i] - cx) / w
                    x[i + 1] = (x[i + 1] - cy) * aspect / w
                    x[i + 2] = x[i + 2] / w
                }
                let wr = b + off, mid = b + off + 27 // muñeca (0) y base del dedo medio (9)
                let dx = x[mid] - x[wr], dy = x[mid + 1] - x[wr + 1]
                let size = max((dx * dx + dy * dy).squareRoot(), 0.001)
                let w0 = (x[wr], x[wr + 1], x[wr + 2])
                for j in 1..<21 {
                    let i = b + off + j * 3
                    x[i] = (x[i] - w0.0) / size * 0.25
                    x[i + 1] = (x[i + 1] - w0.1) / size * 0.25
                    x[i + 2] = (x[i + 2] - w0.2) / size * 0.25
                }
            }
        }
        return x
    }

    /// Mediana como numpy (promedio de los dos centrales si la cantidad es par).
    static func median(_ v: [Float]) -> Float {
        let s = v.sorted(), n = s.count
        return n % 2 == 1 ? s[n / 2] : (s[n / 2 - 1] + s[n / 2]) / 2
    }
}
