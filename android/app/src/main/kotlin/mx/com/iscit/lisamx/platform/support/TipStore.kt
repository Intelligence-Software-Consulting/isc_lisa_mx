package mx.com.iscit.lisamx.platform.support

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Apoyos voluntarios («Apoya el desarrollo») con Google Play Billing. Son productos de un solo pago que se
 * consumen al recibirse y no desbloquean nada. Google cobra y deposita a la cuenta del perfil de pagos.
 * Réplica de `TipStore.swift` (mismos identificadores en App Store Connect).
 */
class TipStore(context: Context, private val scope: CoroutineScope) {
    companion object {
        /** No llevan el monto: una vez creados no se pueden cambiar; el precio se ajusta en cada tienda. */
        private val MAIN_IDS = listOf("lisamx.apoyo.mini", "lisamx.apoyo.chico", "lisamx.apoyo.mediano", "lisamx.apoyo.grande")
        /** «Otro monto»: las tiendas solo venden precios fijos, así que se ofrecen dos apoyos mayores. */
        private val OTHER_IDS = listOf("lisamx.apoyo.extra", "lisamx.apoyo.mega")
        val PRODUCT_IDS = MAIN_IDS + OTHER_IDS
    }

    data class Tip(val details: ProductDetails, val offerToken: String?, val name: String, val price: String, val micros: Long)

    sealed interface Phase {
        data object Idle : Phase
        data class Purchasing(val productId: String) : Phase
        /** Pago en efectivo u otro método que se confirma después. */
        data object Pending : Phase
        data object Thanks : Phase
        data class Failed(val reason: String) : Phase
    }

    /** De menor a mayor precio. */
    var tips by mutableStateOf<List<Tip>>(emptyList())
        private set
    val mainTips get() = tips.filter { it.details.productId !in OTHER_IDS }
    val otherTips get() = tips.filter { it.details.productId in OTHER_IDS }
    var isLoading by mutableStateOf(false)
        private set
    var phase by mutableStateOf<Phase>(Phase.Idle)
        private set

    val isPurchasing: Boolean get() = phase is Phase.Purchasing

    // Play Billing puede responder fuera del hilo principal: todo cambio de estado pasa por `scope` (Main).
    private val client = BillingClient.newBuilder(context.applicationContext)
        .setListener { result, purchases -> scope.launch { onPurchasesUpdated(result, purchases.orEmpty()) } }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    /**
     * Conecta con Play, cierra pagos que quedaron abiertos (Google los reembolsa a los 3 días si no se
     * confirman) y consulta los precios. Se llama al abrir la app y al entrar a la pantalla.
     */
    fun refresh() {
        if (isLoading) return
        isLoading = true
        if (client.isReady) { settleOpenPurchases(); queryProducts(); return }
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                scope.launch {
                    if (result.responseCode == BillingResponseCode.OK) { settleOpenPurchases(); queryProducts() }
                    else isLoading = false
                }
            }
            override fun onBillingServiceDisconnected() { scope.launch { isLoading = false } }
        })
    }

    fun purchase(activity: Activity, tip: Tip) {
        if (isPurchasing) return
        phase = Phase.Purchasing(tip.details.productId)
        val product = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(tip.details)
            .apply { tip.offerToken?.let(::setOfferToken) }.build()
        val result = client.launchBillingFlow(activity,
            BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(product)).build())
        // Si abrió bien, el resultado llega a `onPurchasesUpdated`.
        if (result.responseCode != BillingResponseCode.OK) onPurchasesUpdated(result, emptyList())
    }

    fun dismissMessage() { if (!isPurchasing) phase = Phase.Idle }

    private fun onPurchasesUpdated(result: BillingResult, purchases: List<Purchase>) {
        when (result.responseCode) {
            BillingResponseCode.OK -> {
                phase = Phase.Idle
                purchases.forEach(::settle)
            }
            BillingResponseCode.USER_CANCELED -> phase = Phase.Idle
            BillingResponseCode.ITEM_ALREADY_OWNED -> {
                settleOpenPurchases()
                phase = Phase.Failed("Tu apoyo anterior aún se está procesando. Intenta de nuevo en un momento.")
            }
            else -> phase = Phase.Failed("No se completó el apoyo. Intenta de nuevo más tarde.")
        }
    }

    private fun settleOpenPurchases() {
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        client.queryPurchasesAsync(params) { result, purchases ->
            if (result.responseCode == BillingResponseCode.OK) scope.launch {
                purchases.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }.forEach(::settle)
            }
        }
    }

    private fun settle(purchase: Purchase) {
        if (purchase.products.none { it in PRODUCT_IDS }) return
        when (purchase.purchaseState) {
            Purchase.PurchaseState.PENDING -> phase = Phase.Pending
            Purchase.PurchaseState.PURCHASED -> {
                phase = Phase.Thanks
                // Consumir confirma el pago y permite volver a apoyar. Si falla, se reintenta en el próximo `refresh`.
                client.consumeAsync(ConsumeParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()) { _, _ -> }
            }
            else -> Unit
        }
    }

    private fun queryProducts() {
        val products = PRODUCT_IDS.map {
            QueryProductDetailsParams.Product.newBuilder().setProductId(it).setProductType(BillingClient.ProductType.INAPP).build()
        }
        client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(products).build()) { result, found ->
            scope.launch {
                if (result.responseCode == BillingResponseCode.OK) {
                    tips = found.productDetailsList.mapNotNull { d ->
                        // La primera es la opción de compra «compatible»; si no se marcó en Play Console, la única que haya.
                        (d.oneTimePurchaseOfferDetails ?: d.oneTimePurchaseOfferDetailsList?.firstOrNull())
                            ?.let { Tip(d, it.offerToken, d.name, it.formattedPrice, it.priceAmountMicros) }
                    }.sortedBy { it.micros }
                }
                isLoading = false
            }
        }
    }
}
