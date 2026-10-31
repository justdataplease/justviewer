package com.justdataplease.justviewer.billing

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.justdataplease.justviewer.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The one-time "Remove ads" purchase on Google Play: pay once, no ads. Nothing
 * else depends on it; every feature stays free. Ownership is re-read from Play on
 * every start, so it restores on a new phone and ends if the payment is refunded.
 */
class RemoveAds(context: Context, private val prefs: Prefs) : PurchasesUpdatedListener {

    enum class Status { Ready, Unavailable, Pending }

    private val _owned = MutableStateFlow(prefs.adsRemoved)
    /** True once Play confirms the purchase. Starts from the last known answer. */
    val owned: StateFlow<Boolean> = _owned.asStateFlow()

    private val _price = MutableStateFlow<String?>(null)
    /** The price as Play shows it in the buyer's currency; null until Play answers. */
    val price: StateFlow<String?> = _price.asStateFlow()

    private val _status = MutableStateFlow(Status.Ready)
    val status: StateFlow<Status> = _status.asStateFlow()

    private var details: ProductDetails? = null

    /** Purchases being acknowledged right now, by token, so each is sent once at a time. */
    private val acknowledging = HashSet<String>()
    private val retries = Handler(Looper.getMainLooper())

    private val client = BillingClient.newBuilder(context.applicationContext)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    /** Connects to Play (once) and refreshes the price and what this account owns. */
    fun connect() {
        if (client.isReady) {
            refresh()
            return
        }
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingResponseCode.OK) {
                    queryProduct()
                    refresh()
                } else {
                    _status.value = Status.Unavailable
                }
            }

            override fun onBillingServiceDisconnected() = Unit // reconnects by itself
        })
    }

    private fun queryProduct() {
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PRODUCT_ID)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build()
        client.queryProductDetailsAsync(params) { result, found ->
            val product = found.productDetailsList.firstOrNull()
            details = product
            _price.value = product?.oneTimePurchaseOfferDetails?.formattedPrice
            if (result.responseCode != BillingResponseCode.OK || product == null) _status.value = Status.Unavailable
        }
    }

    /** Asks Play what this account owns. [onDone] gets the answer (also for Restore purchase). */
    fun refresh(onDone: ((Boolean) -> Unit)? = null) {
        if (!client.isReady) {
            onDone?.invoke(_owned.value)
            return
        }
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        client.queryPurchasesAsync(params) { result, purchases ->
            if (result.responseCode == BillingResponseCode.OK) handle(purchases, complete = true)
            onDone?.invoke(_owned.value)
        }
    }

    /** Lets go of Play's billing service; call when the activity that made this is destroyed. */
    fun endConnection() {
        retries.removeCallbacksAndMessages(null)
        acknowledging.clear()
        client.endConnection()
    }

    /** Opens Google Play's payment sheet. False when Play can't sell it right now. */
    fun buy(activity: Activity): Boolean {
        val product = details ?: return false
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product).build()))
            .build()
        return client.launchBillingFlow(activity, params).responseCode == BillingResponseCode.OK
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: List<Purchase>?) {
        when (result.responseCode) {
            BillingResponseCode.OK -> handle(purchases.orEmpty(), complete = false)
            BillingResponseCode.ITEM_ALREADY_OWNED -> refresh()
            else -> Unit // cancelled or failed: nothing changes
        }
    }

    /**
     * [complete] is true for Play's full list of what the account owns, so a
     * missing purchase means it's gone (refunded); an update only adds.
     */
    private fun handle(purchases: List<Purchase>, complete: Boolean) {
        val ours = purchases.filter { PRODUCT_ID in it.products }
        val paid = ours.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        // Play refunds a purchase that isn't acknowledged within three days.
        paid.filter { !it.isAcknowledged }.forEach { acknowledge(it.purchaseToken, attempt = 0) }
        if (complete || paid.isNotEmpty()) {
            _owned.value = paid.isNotEmpty()
            prefs.adsRemoved = paid.isNotEmpty()
        }
        _status.value = when {
            ours.any { it.purchaseState == Purchase.PurchaseState.PENDING } && paid.isEmpty() -> Status.Pending
            details == null && _price.value == null && _status.value == Status.Unavailable -> Status.Unavailable
            else -> Status.Ready
        }
    }

    /**
     * Acknowledges a paid purchase. A failure (Play busy, no network) is tried
     * again after 2, 4 and 8 s, and on every later [refresh] (each start and
     * resume) until Play takes it; the purchase counts as owned meanwhile.
     */
    private fun acknowledge(token: String, attempt: Int) {
        if (!client.isReady || !acknowledging.add(token)) return
        client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()) { result ->
            retries.post {
                acknowledging.remove(token)
                val code = result.responseCode
                val retry = code != BillingResponseCode.OK &&
                    code != BillingResponseCode.ITEM_NOT_OWNED &&
                    code != BillingResponseCode.DEVELOPER_ERROR &&
                    attempt < ACK_RETRIES
                if (retry) retries.postDelayed({ acknowledge(token, attempt + 1) }, ACK_RETRY_MS shl attempt)
            }
        }
    }

    companion object {
        /** The one-time product to create in Play Console. */
        const val PRODUCT_ID = "remove_ads"
        private const val ACK_RETRIES = 3
        private const val ACK_RETRY_MS = 2000L
    }
}
