package xyz.d1n0.donation

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * What [IosDonationStore] needs from StoreKit 2, which only Swift can call. Implemented by
 * `DonationStoreKit` in iosApp and handed to [xyz.d1n0.MainViewController]. Answers go to a
 * callback interface rather than a lambda, so Swift sees a plain `Void` method.
 */
interface StoreKitBridge {
	/** The store's price text by product id, without the products it doesn't know. */
	fun loadPrices(productIds: List<String>, callback: PricesCallback)

	/** Shows the purchase sheet for a product [loadPrices] found, and finishes its transaction. */
	fun purchase(productId: String, callback: PurchaseCallback)
}

interface PricesCallback {
	fun onPrices(prices: Map<String, String>)
}

interface PurchaseCallback {
	fun onResult(result: DonationResult)
}

/** Set before the UI is shown, see [xyz.d1n0.MainViewController]. */
internal var storeKitBridge: StoreKitBridge? = null

class IosDonationStore : DonationStore {
	// hidden until it has been built on a Mac and run on an iPhone, see issue #284
	override val isSupported = false

	override suspend fun options(): List<DonationOption> {
		val bridge = storeKitBridge ?: return emptyList()
		val prices = suspendCancellableCoroutine { continuation ->
			bridge.loadPrices(
				DonationTier.entries.map { it.productId },
				object : PricesCallback {
					override fun onPrices(prices: Map<String, String>) = continuation.resume(prices)
				},
			)
		}
		return DonationTier.entries.mapNotNull { tier -> prices[tier.productId]?.let { DonationOption(tier, it) } }
	}

	override suspend fun donate(tier: DonationTier): DonationResult {
		val bridge = storeKitBridge ?: return DonationResult.Failed
		return suspendCancellableCoroutine { continuation ->
			bridge.purchase(
				tier.productId,
				object : PurchaseCallback {
					override fun onResult(result: DonationResult) = continuation.resume(result)
				},
			)
		}
	}
}
