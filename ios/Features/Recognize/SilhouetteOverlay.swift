import SwiftUI
import LisaCore

/// Estado visual de la silueta. No depende solo del color: cambia el trazo (punteado → sólido)
/// y siempre va acompañado de texto.
enum SilhouetteStyle: Equatable {
    case neutral, active(progress: Double), ready

    init(_ s: FramingState) {
        switch s {
        case .searching: self = .neutral
        case .stabilizing(let p): self = .active(progress: p)
        case .ready: self = .ready
        }
    }
}

/// Silueta guía de cabeza, hombros, torso y zonas de manos, dibujada en coordenadas
/// normalizadas de la imagen (16:9 en horizontal, 9:16 en vertical) a partir de `SilhouetteGeometry`.
/// Se espeja junto con la vista previa para coincidir con lo que la persona ve.
struct SilhouetteShape: Shape {
    var mirrored: Bool
    let geometry: SilhouetteGeometry

    func path(in rect: CGRect) -> Path {
        func pt(_ x: Double, _ y: Double) -> CGPoint {
            let xx = mirrored ? 1 - x : x
            return CGPoint(x: rect.minX + xx * rect.width, y: rect.minY + y * rect.height)
        }
        let g = geometry
        let noseX = g.noseX, noseY = g.noseY
        let rsX = g.rightShoulderX, lsX = g.leftShoulderX
        let shY = g.shoulderY
        let shoulderW = g.shoulderWidth
        let hipY = g.hipsY
        // Distancias verticales proporcionales al ancho de hombros (en píxeles), para que
        // la silueta mantenga su forma en 16:9 y en 9:16.
        let unit = shoulderW * rect.width / rect.height

        var p = Path()
        // Cabeza: ancho ≈ 40 % del ancho de hombros; alto ≈ 1.3× el ancho (en píxeles reales).
        let headWpx = shoulderW * 0.42 * rect.width
        let headHpx = headWpx * 1.3
        let headCenter = pt(noseX, noseY - unit * 0.062)
        p.addEllipse(in: CGRect(x: headCenter.x - headWpx / 2, y: headCenter.y - headHpx / 2, width: headWpx, height: headHpx))

        // Cuello, hombros y torso.
        let neckTop = CGPoint(x: headCenter.x, y: headCenter.y + headHpx / 2)
        let neckHalf = headWpx * 0.22
        let neckY = pt(0, shY - unit * 0.185).y
        let shL = pt(rsX - shoulderW * 0.08, shY + unit * 0.062)
        let shR = pt(lsX + shoulderW * 0.08, shY + unit * 0.062)
        let hipHalf = shoulderW * 0.36
        let hipL = pt(noseX - hipHalf, hipY), hipR = pt(noseX + hipHalf, hipY)

        p.move(to: CGPoint(x: neckTop.x - neckHalf, y: neckTop.y - 2))
        p.addLine(to: CGPoint(x: neckTop.x - neckHalf, y: neckY))
        p.addQuadCurve(to: shL, control: CGPoint(x: shL.x + (neckTop.x - shL.x) * 0.25, y: neckY))
        p.addQuadCurve(to: hipL, control: CGPoint(x: shL.x, y: (shL.y + hipL.y) / 2))
        p.move(to: CGPoint(x: neckTop.x + neckHalf, y: neckTop.y - 2))
        p.addLine(to: CGPoint(x: neckTop.x + neckHalf, y: neckY))
        p.addQuadCurve(to: shR, control: CGPoint(x: shR.x - (shR.x - neckTop.x) * 0.25, y: neckY))
        p.addQuadCurve(to: hipR, control: CGPoint(x: shR.x, y: (shR.y + hipR.y) / 2))
        return p
    }
}

/// Zonas de acción de las manos, a la altura del pecho y a ambos lados.
struct HandZonesShape: Shape {
    var mirrored: Bool
    let geometry: SilhouetteGeometry

    func path(in rect: CGRect) -> Path {
        let rsX = geometry.rightShoulderX, lsX = geometry.leftShoulderX
        let shY = geometry.shoulderY
        let unit = geometry.shoulderWidth * rect.width / rect.height
        let w = (lsX - rsX) * rect.width
        // 18-dic: zonas más chicas (antes 0.36), del tamaño aproximado de una mano a esa distancia.
        let r = w * 0.22
        var p = Path()
        for x in [rsX - (lsX - rsX) * 0.15, lsX + (lsX - rsX) * 0.15] {
            let xx = mirrored ? 1 - x : x
            let c = CGPoint(x: rect.minX + xx * rect.width, y: rect.minY + (shY + unit * 0.49) * rect.height)
            p.addRoundedRect(in: CGRect(x: c.x - r, y: c.y - r * 1.1, width: 2 * r, height: 2.2 * r),
                             cornerSize: CGSize(width: r * 0.6, height: r * 0.6))
        }
        return p
    }
}

struct SilhouetteOverlay: View {
    let style: SilhouetteStyle
    let mirrored: Bool
    let geometry: SilhouetteGeometry
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var color: Color {
        switch style {
        case .neutral: return .white.opacity(0.45)
        case .active: return .white.opacity(0.9)
        case .ready: return Brand.go
        }
    }
    private var stroke: StrokeStyle {
        switch style {
        case .neutral: return StrokeStyle(lineWidth: 3, lineCap: .round, dash: [10, 8])
        case .active: return StrokeStyle(lineWidth: 4, lineCap: .round, dash: [18, 4])
        case .ready: return StrokeStyle(lineWidth: 5, lineCap: .round)
        }
    }

    var body: some View {
        ZStack {
            SilhouetteShape(mirrored: mirrored, geometry: geometry)
                .fill(Color.white.opacity(style == .ready ? 0.0 : 0.06))
            SilhouetteShape(mirrored: mirrored, geometry: geometry)
                .stroke(color, style: stroke)
                .shadow(color: .black.opacity(0.5), radius: 3)
            HandZonesShape(mirrored: mirrored, geometry: geometry)
                .stroke(color.opacity(0.7), style: StrokeStyle(lineWidth: 2, dash: [4, 6]))
        }
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.25), value: style)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}
