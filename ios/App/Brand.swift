import SwiftUI

/// Identidad LISA Mx: negro profundo, blanco y rojo ISC.
/// El rojo #D9121B (217, 18, 27) se muestreó del logo maestro; es provisional hasta tener la guía oficial de ISC.
enum Brand {
    static let red = Color("BrandRed")
    /// Señal de "listo, comienza a signar" (decisión del usuario 15-dic: verde, no rojo).
    /// `go` es brillante para trazos sobre el video; `goStrong` lleva texto blanco (contraste ≥ 4.5:1).
    static let go = Color(red: 0.204, green: 0.780, blue: 0.349)        // #34C759
    static let goStrong = Color(red: 0.082, green: 0.502, blue: 0.239)  // #15803D
    static let black = Color("BrandBlack")
    static let white = Color.white
    static let muted = Color.white.opacity(0.62)
    static let surface = Color.white.opacity(0.08)
    static let stroke = Color.white.opacity(0.16)
}

struct LisaLogo: View {
    var height: CGFloat = 180
    var body: some View {
        Image("LisaLogo")
            .resizable()
            .interpolation(.high)
            .scaledToFit()
            .frame(height: height)
            .accessibilityLabel("LISA Mx. LSM, IA, México")
    }
}

/// Botón principal: blanco sobre negro, alto mínimo de 56 pt, compatible con Dynamic Type.
struct PrimaryButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .frame(maxWidth: .infinity, minHeight: 56)
            .padding(.horizontal, 20)
            .foregroundStyle(Brand.black)
            .background(Brand.white, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .opacity(configuration.isPressed ? 0.8 : 1)
            .scaleEffect(configuration.isPressed ? 0.98 : 1)
    }
}

struct SecondaryButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .frame(maxWidth: .infinity, minHeight: 52)
            .padding(.horizontal, 20)
            .foregroundStyle(Brand.white)
            .background(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(Brand.stroke, lineWidth: 1))
            .opacity(configuration.isPressed ? 0.7 : 1)
    }
}
