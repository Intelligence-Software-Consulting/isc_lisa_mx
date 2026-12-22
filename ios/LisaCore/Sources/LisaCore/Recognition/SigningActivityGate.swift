import Foundation

/// Evita inferir cuando nadie está signando (manos en reposo en la cintura, las piernas o la mesa).
///
/// El modelo siempre devuelve alguna palabra, aunque la ventana no tenga una seña: en el entrenamiento
/// todas las ventanas eran señas. Esta regla deja pasar una ventana solo si, en al menos `minRaisedFraction`
/// de sus cuadros, alguna muñeca está en el espacio de signado: a menos de `maxWristDepth` anchos de hombros
/// por debajo de la línea de hombros.
///
/// Calibración (17-dic-2026) con 13 ventanas reales del entrenamiento (`ml/fixtures`): la muñeca más alta
/// de cada ventana queda entre −0.38 y 0.27 anchos de hombros; con 0.8 la fracción de cuadros «arriba» va
/// de 0.5 a 1.0. Las manos colgando o en el regazo quedan ≈1.2–1.6 anchos por debajo.
public struct SigningActivityGate: Sendable, Equatable {
    public var maxWristDepth: Float
    public var minRaisedFraction: Float

    /// 22-dic-2026: `minRaisedFraction` 0.25 → 0.4. Corta antes las ventanas de transición (manos subiendo
    /// o bajando), que el modelo confundía con otras palabras; las ventanas del entrenamiento siguen pasando (≥0.5).
    public init(maxWristDepth: Float = 0.8, minRaisedFraction: Float = 0.4) {
        self.maxWristDepth = maxWristDepth
        self.minRaisedFraction = minRaisedFraction
    }

    /// - Parameters:
    ///   - values: ventana plana [cuadros × 226] en coordenadas de imagen (antes de cualquier normalización).
    ///   - imageAspect: alto/ancho de la imagen (9/16 en horizontal).
    public func isSigning(values: [Float], frames: Int, imageAspect: Float) -> Bool {
        let n = KeypointLayout.featuresPerFrame
        guard frames > 0, values.count == frames * n else { return true }
        // Hombros: mediana de la ventana (pose 11 = izquierdo, 12 = derecho; 4 valores por punto).
        var widths: [Float] = [], ys: [Float] = []
        for f in 0..<frames {
            let b = f * n
            let lx = values[b + 44], ly = values[b + 45], rx = values[b + 48], ry = values[b + 49]
            guard lx != 0 || ly != 0, rx != 0 || ry != 0 else { continue }
            widths.append(abs(lx - rx)); ys.append((ly + ry) / 2)
        }
        guard !widths.isEmpty else { return true } // sin hombros no se puede juzgar: no bloquear
        let width = widths.sorted()[widths.count / 2]
        let shoulderY = ys.sorted()[ys.count / 2]
        // El ancho se mide en x; en y la misma distancia física vale width / aspect.
        let widthInY = width / max(imageAspect, 0.01)
        guard widthInY > 0 else { return true }

        var raised = 0
        for f in 0..<frames {
            let b = f * n
            for offset in [100, 163] { // muñeca = punto 0 de cada mano
                let x = values[b + offset], y = values[b + offset + 1]
                guard x != 0 || y != 0 else { continue }
                if (y - shoulderY) / widthInY < maxWristDepth { raised += 1; break }
            }
        }
        return Float(raised) / Float(frames) >= minRaisedFraction
    }
}
