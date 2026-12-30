package com.wouldyouratherextreme.game.billing

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * The real Premium purchase through Google Play (a one-time product, no subscription).
 *
 * - The product must exist in Play Console with the id [PRODUCT_ID] (type: one-time product).
 * - The app itself never sees any payment details; Google Play handles the whole payment.
 * - Earlier purchases are restored automatically when the app starts (new phone, reinstall).
 *
 * Everything the screen needs ([price], [owned], [message]) is Compose state, so the UI updates by itself.
 */
class PremiumBilling(context: Context) {

    /** The local price from Google Play, e.g. "$1.00" or "CHF 1.00". Null until Google Play answered. */
    var price: String? by mutableStateOf(null)
        private set

    /** True once Google Play confirms that this Google account bought Premium. */
    var owned: Boolean by mutableStateOf(false)
        private set

    /** A short message for the player when something is not ready or went wrong; null when all is fine. */
    var message: String? by mutableStateOf("Connecting to Google Play…")
        private set

    private val mainThread = Handler(Looper.getMainLooper())
    private var productDetails: ProductDetails? = null

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener { result, purchases -> onMain { onPurchasesUpdated(result, purchases) } }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    /** Connects to Google Play, loads the price and restores an earlier purchase. */
    fun start() {
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                onMain {
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        loadProduct()
                        restore()
                    } else {
                        message = UNAVAILABLE
                    }
                }
            }

            override fun onBillingServiceDisconnected() {
                // The library reconnects by itself (enableAutoServiceReconnection).
            }
        })
    }

    fun stop() {
        client.endConnection()
    }

    /** Opens Google Play's payment sheet. */
    fun buy(activity: Activity) {
        val details = productDetails
        if (details == null) {
            message = UNAVAILABLE
            loadProduct()
            return
        }
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(details).build()),
            )
            .build()
        val result = client.launchBillingFlow(activity, params)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            message = "The purchase could not be started. Please try again."
        }
    }

    /** Asks Google Play again whether Premium was already bought (the "Restore purchase" button). */
    fun restore() {
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        client.queryPurchasesAsync(params) { result, purchases ->
            onMain {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    purchases.forEach(::handlePurchase)
                }
            }
        }
    }

    private fun loadProduct() {
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PRODUCT_ID)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build()
        client.queryProductDetailsAsync(params) { result, queryResult ->
            onMain {
                val details = queryResult.productDetailsList.firstOrNull { it.productId == PRODUCT_ID }
                if (result.responseCode == BillingClient.BillingResponseCode.OK && details != null) {
                    productDetails = details
                    @Suppress("DEPRECATION")
                    val offer = details.oneTimePurchaseOfferDetails
                    price = offer?.formattedPrice
                    message = null
                } else {
                    message = UNAVAILABLE
                }
            }
        }
    }

    private fun onPurchasesUpdated(result: BillingResult, purchases: List<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> purchases.orEmpty().forEach(::handlePurchase)
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> restore()
            BillingClient.BillingResponseCode.USER_CANCELED -> Unit
            else -> message = "The purchase did not go through. Nothing was charged. Please try again."
        }
    }

    private fun handlePurchase(purchase: Purchase) {
        @Suppress("DEPRECATION")
        val productIds = purchase.products
        if (PRODUCT_ID !in productIds) return
        when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> {
                owned = true
                message = null
                // Google refunds purchases that are not confirmed ("acknowledged") within 3 days.
                if (!purchase.isAcknowledged) {
                    val params = AcknowledgePurchaseParams.newBuilder()
                        .setPurchaseToken(purchase.purchaseToken)
                        .build()
                    client.acknowledgePurchase(params) { }
                }
            }
            Purchase.PurchaseState.PENDING ->
                message = "Your payment is still being processed. Premium unlocks as soon as it is done."
            else -> Unit
        }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainThread.post(block)
    }

    companion object {
        /** Must match the product id created in Play Console (Monetize → Products → One-time products). */
        const val PRODUCT_ID = "premium_unlock"

        private const val UNAVAILABLE =
            "Google Play is not available right now. Check your internet connection and try again."
    }
}
