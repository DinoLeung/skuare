package xyz.d1n0.donation

import kotlinx.coroutines.CompletableDeferred

class FakeDonationStore(
	var offered: List<DonationOption> = listOf(DonationOption(DonationTier.Five, "$5.00")),
) : DonationStore {
	override val isSupported = true

	val donated = mutableListOf<DonationTier>()

	/** Completed by the test, like the user closing the store's sheet. */
	var purchase = CompletableDeferred<DonationResult>()

	override suspend fun options() = offered

	override suspend fun donate(tier: DonationTier): DonationResult {
		donated += tier
		return purchase.await()
	}
}
