package xyz.d1n0.donation

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.core.content.edit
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.d1n0.Log
import java.lang.ref.WeakReference
import kotlin.coroutines.resume

/**
 * Donations through Play Billing, as consumable one-time products. Each purchase is consumed, which
 * also acknowledges it, Google refunds one not acknowledged within three days.
 *
 * Play is only contacted once the donation screen is opened, or at a later start while a purchase
 * may still have to be consumed.
 */
class PlayDonationStore(private val context: Context) : DonationStore {
	// the APK from GitHub can't buy. A debug build shows the screen, so it can be worked on
	override val isSupported: Boolean by lazy {
		context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 ||
			runCatching {
				context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
			}.getOrNull() == PLAY_STORE_PACKAGE
	}

	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	private val preferences by lazy { context.getSharedPreferences("donations", Context.MODE_PRIVATE) }
	private var activity = WeakReference<Activity>(null)
	private var products = emptyMap<DonationTier, ProductDetails>()

	/** A [donate] call waiting for the purchase sheet to close. */
	private class Waiting(val tier: DonationTier) {
		val result = CompletableDeferred<DonationResult>()
	}

	private var waiting: Waiting? = null

	/** Counts the purchase sheets opened, see [consumePurchases]. */
	private var attempts = 0
	private val connectMutex = Mutex()

	private val client by lazy {
		BillingClient.newBuilder(context)
			.setListener(::onPurchasesUpdated)
			.enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
			.enableAutoServiceReconnection()
			.build()
	}

	/** The activity the purchase sheet opens over. Also finishes a purchase left from before. */
	fun onResume(activity: Activity) {
		this.activity = WeakReference(activity)
		if (preferences.getBoolean(KEY_UNFINISHED, false)) {
			scope.launch { if (connect()) consumePurchases() }
		}
	}

	override suspend fun options(): List<DonationOption> {
		if (!connect()) return emptyList()
		// a purchase left unconsumed would refuse the next one of the same amount
		consumePurchases()
		products = queryProducts()
		return DonationTier.entries.mapNotNull { tier ->
			val price = products[tier]?.oneTimePurchaseOfferDetails?.formattedPrice
			price?.let { DonationOption(tier, it) }
		}
	}

	override suspend fun donate(tier: DonationTier): DonationResult {
		val product = products[tier] ?: return DonationResult.Failed
		if (!connect()) return DonationResult.Failed
		val activity = activity.get() ?: return DonationResult.Failed
		val attempt = Waiting(tier)
		waiting = attempt
		attempts++
		// before the sheet, the process may die while it is open
		preferences.edit { putBoolean(KEY_UNFINISHED, true) }

		val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
			.setProductDetails(product)
			.apply { product.oneTimePurchaseOfferDetails?.offerToken?.let(::setOfferToken) }
			.build()
		val launched = client.launchBillingFlow(
			activity,
			BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(productParams)).build(),
		)
		if (launched.responseCode != BillingResponseCode.OK) {
			Log.w { "Couldn't open the purchase sheet: ${launched.responseCode} ${launched.debugMessage}" }
			return DonationResult.Failed
		}
		return attempt.result.await()
	}

	private fun onPurchasesUpdated(billingResult: BillingResult, purchases: List<Purchase>?) {
		// taken before anything suspends, another donation may be waiting by then
		val attempt = waiting
		scope.launch {
			val result = when (billingResult.responseCode) {
				BillingResponseCode.OK -> {
					purchases.orEmpty().forEach { consume(it) }
					// an earlier donation approved late also arrives here, it isn't this one's answer
					val own = attempt?.let { a -> purchases.orEmpty().find { a.tier.productId in it.products } }
						?: return@launch
					if (own.purchaseState == Purchase.PurchaseState.PENDING) DonationResult.Pending
					else DonationResult.Completed
				}

				BillingResponseCode.USER_CANCELED -> DonationResult.Cancelled
				else -> {
					Log.w { "Purchase failed: ${billingResult.responseCode} ${billingResult.debugMessage}" }
					// e.g. the same amount still waits for its payment
					if (billingResult.responseCode == BillingResponseCode.ITEM_ALREADY_OWNED &&
						attempt != null && attempt.tier.productId in consumePurchases()
					) DonationResult.Pending
					else DonationResult.Failed
				}
			}
			attempt?.result?.complete(result)
			if (waiting === attempt) waiting = null
		}
	}

	private suspend fun connect(): Boolean = connectMutex.withLock {
		if (client.isReady) return true
		suspendCancellableCoroutine { continuation ->
			client.startConnection(object : BillingClientStateListener {
				override fun onBillingSetupFinished(billingResult: BillingResult) {
					if (continuation.isActive) continuation.resume(billingResult.responseCode == BillingResponseCode.OK)
				}

				override fun onBillingServiceDisconnected() {
					if (continuation.isActive) continuation.resume(false)
				}
			})
		}
	}

	private suspend fun queryProducts(): Map<DonationTier, ProductDetails> {
		val params = QueryProductDetailsParams.newBuilder()
			.setProductList(
				DonationTier.entries.map {
					QueryProductDetailsParams.Product.newBuilder()
						.setProductId(it.productId)
						.setProductType(BillingClient.ProductType.INAPP)
						.build()
				},
			)
			.build()
		return suspendCancellableCoroutine { continuation ->
			client.queryProductDetailsAsync(params) { billingResult, details ->
				if (billingResult.responseCode != BillingResponseCode.OK) {
					Log.w { "Couldn't get the products: ${billingResult.responseCode} ${billingResult.debugMessage}" }
				}
				val byId = details.productDetailsList.associateBy { it.productId }
				continuation.resume(
					DonationTier.entries.mapNotNull { tier -> byId[tier.productId]?.let { tier to it } }.toMap(),
				)
			}
		}
	}

	/** Consumes what is paid for. Returns the products still waiting for their payment. */
	private suspend fun consumePurchases(): Set<String> {
		val attemptsBefore = attempts
		val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
		val purchases = suspendCancellableCoroutine<List<Purchase>?> { continuation ->
			client.queryPurchasesAsync(params) { billingResult, purchases ->
				continuation.resume(purchases.takeIf { billingResult.responseCode == BillingResponseCode.OK })
			}
		} ?: return emptySet()
		val consumed = purchases.map { consume(it) }
		// not if a sheet opened meanwhile, its purchase may be missing from this list
		if (consumed.all { it } && attempts == attemptsBefore) preferences.edit { putBoolean(KEY_UNFINISHED, false) }
		return purchases.filter { it.purchaseState == Purchase.PurchaseState.PENDING }
			.flatMap { it.products }
			.toSet()
	}

	/** Whether nothing is left to do for [purchase]. A pending one can't be consumed yet. */
	private suspend fun consume(purchase: Purchase): Boolean {
		if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) return false
		val params = ConsumeParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()
		return suspendCancellableCoroutine { continuation ->
			client.consumeAsync(params) { billingResult, _ ->
				continuation.resume(billingResult.responseCode == BillingResponseCode.OK)
			}
		}
	}

	private companion object {
		const val PLAY_STORE_PACKAGE = "com.android.vending"
		const val KEY_UNFINISHED = "unfinished"
	}
}
