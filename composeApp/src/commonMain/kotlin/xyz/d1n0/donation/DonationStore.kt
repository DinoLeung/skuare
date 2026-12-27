package xyz.d1n0.donation

/**
 * The amounts that can be given, one consumable product each. Neither store lets the user type an
 * amount. The same ids are set up in Play Console and App Store Connect, with the prices US$5, 10,
 * 15 and 20. The price shown is always the store's, see [DonationOption.price].
 */
enum class DonationTier(val productId: String) {
	Five("donation_5"),
	Ten("donation_10"),
	Fifteen("donation_15"),
	Twenty("donation_20"),
}

/**
 * @property price As the store formats it, in the buyer's currency.
 */
data class DonationOption(val tier: DonationTier, val price: String)

enum class DonationResult {
	Completed,

	/** Waiting for the store, e.g. a slow payment method or a parent's approval. */
	Pending,
	Cancelled,
	Failed,
}

/**
 * Takes donations through the platform's store. Donating unlocks nothing, so nothing is stored or
 * restored.
 */
interface DonationStore {
	/**
	 * Whether this build can take a donation at all, the menu item is hidden where it can't. Known
	 * without asking the store, which is only contacted once the user opens the donation screen.
	 */
	val isSupported: Boolean

	/** The amounts the store offers, smallest first. Empty if it can't be reached. */
	suspend fun options(): List<DonationOption>

	/** Shows the store's own purchase sheet and returns once it is done. */
	suspend fun donate(tier: DonationTier): DonationResult
}

class UnsupportedDonationStore : DonationStore {
	override val isSupported = false

	override suspend fun options(): List<DonationOption> = emptyList()

	override suspend fun donate(tier: DonationTier) = DonationResult.Failed
}
