import Foundation
import Observation
import StoreKit

/// Apoyos voluntarios («Apoya el desarrollo») con StoreKit 2. Son compras consumibles que no desbloquean nada:
/// Apple cobra y deposita a la cuenta bancaria configurada en App Store Connect.
/// Réplica en Android: `TipStore.kt` (mismos identificadores en Google Play).
@MainActor
@Observable
final class TipStore {
    /// Identificadores dados de alta en App Store Connect y Google Play. Una vez creados no se pueden
    /// cambiar ni reutilizar, por eso no llevan el monto: el precio se ajusta en cada tienda.
    static let productIDs = ["lisamx.apoyo.mini", "lisamx.apoyo.chico", "lisamx.apoyo.mediano", "lisamx.apoyo.grande"] + otherIDs
    /// «Otro monto»: las tiendas solo venden precios fijos, así que se ofrecen dos apoyos mayores.
    static let otherIDs = ["lisamx.apoyo.extra", "lisamx.apoyo.mega"]

    enum Phase: Equatable {
        case idle
        case purchasing(productID: String)
        /// Falta una autorización (p. ej. «Pedir permiso para comprar» en familia).
        case pending
        case thanks
        case failed(String)
    }

    /// De menor a mayor precio.
    private(set) var products: [Product] = []
    var mainProducts: [Product] { products.filter { !Self.otherIDs.contains($0.id) } }
    var otherProducts: [Product] { products.filter { Self.otherIDs.contains($0.id) } }
    private(set) var isLoading = false
    private(set) var phase: Phase = .idle

    @ObservationIgnored private var updatesTask: Task<Void, Never>?

    var isPurchasing: Bool {
        if case .purchasing = phase { return true }
        return false
    }

    /// Se llama al abrir la app: recibe pagos aprobados después o que quedaron sin cerrar.
    func start() {
        guard updatesTask == nil else { return }
        updatesTask = Task { [weak self] in
            for await update in StoreKit.Transaction.updates {
                await self?.settle(update)
            }
        }
    }

    func loadProducts() async {
        guard products.isEmpty, !isLoading else { return }
        isLoading = true
        defer { isLoading = false }
        let found = (try? await Product.products(for: Self.productIDs)) ?? []
        products = found.sorted { $0.price < $1.price }
    }

    func purchase(_ product: Product) async {
        guard !isPurchasing else { return }
        guard AppStore.canMakePayments else {
            phase = .failed("Las compras están desactivadas en este dispositivo.")
            return
        }
        phase = .purchasing(productID: product.id)
        do {
            switch try await product.purchase() {
            case .success(let result): await settle(result)
            case .pending: phase = .pending
            case .userCancelled: phase = .idle
            @unknown default: phase = .idle
            }
        } catch {
            phase = .failed("No se completó el apoyo. Intenta de nuevo más tarde.")
        }
    }

    func dismissMessage() {
        if !isPurchasing { phase = .idle }
    }

    /// Agradece solo si Apple firmó el pago, y siempre cierra la transacción verificada para que no se repita.
    private func settle(_ result: VerificationResult<StoreKit.Transaction>) async {
        guard case .verified(let transaction) = result else {
            phase = .failed("No se pudo verificar el pago con Apple.")
            return
        }
        guard Self.productIDs.contains(transaction.productID) else { return }
        await transaction.finish()
        if transaction.revocationDate == nil { phase = .thanks }
    }
}
