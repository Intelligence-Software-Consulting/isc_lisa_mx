import StoreKit
import SwiftUI

/// «Apoya el desarrollo»: propina voluntaria a ISC con la compra integrada de Apple.
struct SupportView: View {
    @Environment(TipStore.self) private var tips

    var body: some View {
        InfoPage(title: "Apoya el desarrollo") {
            Paragraph("LISA Mx es gratuita y lo seguirá siendo para todas las personas. Si quieres ayudar a que mejore, puedes dejar un apoyo voluntario a **Intelligence Software Consulting (ISC)**, el equipo que la desarrolla.")

            if tips.products.isEmpty {
                unavailable
            } else {
                VStack(spacing: 12) {
                    ForEach(tips.mainProducts) { TipButton(product: $0) }
                    if !tips.otherProducts.isEmpty {
                        Text("Otro monto").font(.headline).foregroundStyle(Brand.white)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.top, 8)
                            .accessibilityAddTraits(.isHeader)
                        ForEach(tips.otherProducts) { TipButton(product: $0) }
                    }
                }
            }

            message

            Paragraph("Tu apoyo no desbloquea funciones ni palabras: la app es la misma para todas las personas.")
            Paragraph("Apple hace el cobro con tu cuenta. ISC no recibe los datos de tu tarjeta. No es un donativo deducible de impuestos.")
            Link("Términos de las aportaciones", destination: AppConfig.legal("terminos"))
                .font(.body.weight(.semibold))
                .foregroundStyle(Brand.white)
                .underline()
        }
        .task { await tips.loadProducts() }
        .onDisappear { tips.dismissMessage() }
        .onChange(of: tips.phase) { _, phase in
            if let text = Self.text(for: phase) { AccessibilityNotification.Announcement(text).post() }
        }
    }

    @ViewBuilder private var unavailable: some View {
        if tips.isLoading {
            ProgressView("Consultando la App Store…").tint(Brand.white).frame(maxWidth: .infinity)
        } else {
            VStack(alignment: .leading, spacing: 14) {
                Paragraph("Los apoyos no están disponibles en este momento.")
                Button("Reintentar") { Task { await tips.loadProducts() } }
                    .buttonStyle(SecondaryButtonStyle())
            }
        }
    }

    @ViewBuilder private var message: some View {
        if let text = Self.text(for: tips.phase) {
            Label(text, systemImage: Self.icon(for: tips.phase))
                .font(.body.weight(.semibold))
                .foregroundStyle(Brand.white)
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(tips.phase == .thanks ? Brand.goStrong : Brand.surface,
                            in: RoundedRectangle(cornerRadius: 14))
        }
    }

    private static func text(for phase: TipStore.Phase) -> String? {
        switch phase {
        case .idle, .purchasing: nil
        case .pending: "Tu apoyo está pendiente de autorización. Te avisaremos aquí cuando se apruebe."
        case .thanks: "¡Gracias! Recibimos tu apoyo para LISA Mx."
        case .failed(let reason): reason
        }
    }

    private static func icon(for phase: TipStore.Phase) -> String {
        switch phase {
        case .thanks: "heart.fill"
        case .pending: "clock"
        default: "exclamationmark.triangle"
        }
    }
}

private struct TipButton: View {
    let product: Product
    @Environment(TipStore.self) private var tips

    var body: some View {
        Button {
            Task { await tips.purchase(product) }
        } label: {
            HStack {
                Text(product.displayName)
                Spacer()
                if tips.phase == .purchasing(productID: product.id) {
                    ProgressView().tint(Brand.black)
                } else {
                    Text(product.displayPrice).monospacedDigit()
                }
            }
        }
        .buttonStyle(PrimaryButtonStyle())
        .disabled(tips.isPurchasing)
        .accessibilityLabel("\(product.displayName), \(product.displayPrice)")
        .accessibilityHint("Abre la confirmación de pago de Apple")
    }
}
