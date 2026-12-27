package xyz.d1n0.ui.screen.donation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import xyz.d1n0.donation.DonationResult
import xyz.d1n0.donation.DonationTier
import xyz.d1n0.donation.FakeDonationStore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DonationScreenViewModelTest {
	private val store = FakeDonationStore()

	@BeforeTest
	fun setUp() {
		Dispatchers.setMain(UnconfinedTestDispatcher())
	}

	@AfterTest
	fun tearDown() {
		Dispatchers.resetMain()
	}

	@Test
	fun showsWhatTheStoreOffers() {
		assertEquals(store.offered, DonationScreenViewModel(store).state.value.options)
	}

	@Test
	fun retryAsksTheStoreAgain() {
		val offered = store.offered
		store.offered = emptyList()
		val viewModel = DonationScreenViewModel(store)
		assertEquals(emptyList(), viewModel.state.value.options)

		store.offered = offered
		viewModel.load()
		assertEquals(offered, viewModel.state.value.options)
	}

	@Test
	fun aSecondTapWhileTheSheetOpensIsIgnored() {
		val viewModel = DonationScreenViewModel(store)
		viewModel.donate(DonationTier.Five)
		viewModel.donate(DonationTier.Ten)

		assertTrue(viewModel.state.value.isDonating)
		assertEquals(listOf(DonationTier.Five), store.donated)

		store.purchase.complete(DonationResult.Completed)
		assertFalse(viewModel.state.value.isDonating)
		assertEquals(DonationResult.Completed, viewModel.state.value.result)
	}

	@Test
	fun cancellingShowsNoMessage() {
		val viewModel = DonationScreenViewModel(store)
		store.purchase = CompletableDeferred(DonationResult.Cancelled)
		viewModel.donate(DonationTier.Five)

		assertFalse(viewModel.state.value.isDonating)
		assertNull(viewModel.state.value.result)
	}
}
