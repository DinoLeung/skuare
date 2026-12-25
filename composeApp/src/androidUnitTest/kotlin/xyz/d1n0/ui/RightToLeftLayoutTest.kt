package xyz.d1n0.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import xyz.d1n0.data.database.PressedLocation
import xyz.d1n0.data.database.PressedLocationWithWatch
import xyz.d1n0.kasio.model.DstSettings
import xyz.d1n0.kasio.model.WorldClock
import xyz.d1n0.ui.component.ClockCard
import xyz.d1n0.ui.component.SwitchField
import xyz.d1n0.ui.component.anticlockwiseIcon
import xyz.d1n0.ui.component.clockwiseIcon
import xyz.d1n0.ui.screen.locations.LocationsScreenContent
import xyz.d1n0.ui.screen.locations.LocationsUiState
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Lays out UI right to left, as for Arabic or Hebrew, and checks that start and end swap sides.
 * The text stays English, only the layout direction changes.
 */
@RunWith(RobolectricTestRunner::class)
// the Espresso that ui-test brings calls a hidden method that newer Android no longer has
@Config(sdk = [35])
class RightToLeftLayoutTest {
	@get:Rule
	val compose = createComposeRule()

	private fun setRightToLeftContent(content: @Composable () -> Unit) {
		compose.setContent {
			CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, content = content)
		}
	}

	// unmerged, so a clickable parent doesn't stand in for the node itself
	private fun text(text: String) = compose.onNodeWithText(text, useUnmergedTree = true)

	private fun icon(description: String) =
		compose.onNodeWithContentDescription(description, useUnmergedTree = true)

	private fun SemanticsNodeInteraction.bounds(): DpRect = getUnclippedBoundsInRoot()

	private fun assertLeftOf(left: SemanticsNodeInteraction, right: SemanticsNodeInteraction) {
		val leftBounds = left.bounds()
		val rightBounds = right.bounds()
		assertTrue(leftBounds.right <= rightBounds.left, "$leftBounds is not left of $rightBounds")
	}

	@Test
	fun switchFieldPutsTheSwitchLeftOfTheTitle() {
		setRightToLeftContent { SwitchField(title = "Title", check = true, onCheckedChange = {}) }

		val title = text("Title").bounds()
		val root = compose.onRoot().bounds()
		assertTrue(title.left > root.left, "no room for the switch left of $title")
		assertTrue(title.right == root.right, "$title does not start at the right of $root")
	}

	@Test
	fun clockCardStartsAtTheRight() {
		setRightToLeftContent {
			ClockCard(clock = WorldClock.fromTimeZoneId(95, DstSettings(true, false)), onClick = {})
		}

		assertLeftOf(text("DST"), icon("World Time"))
	}

	@Test
	fun locationsTitleBarStartsAtTheRight() {
		val location = PressedLocation(
			id = 1,
			watchAddress = "AA:BB:CC:DD:EE:FF",
			watchName = "CASIO GW-B5600",
			pressedAt = Instant.fromEpochMilliseconds(1792220000000),
			latitude = 22.2793,
			longitude = 114.16281,
			accuracyMeters = null,
		)
		setRightToLeftContent {
			LocationsScreenContent(
				state = LocationsUiState(locations = listOf(PressedLocationWithWatch(location, pairedDisplayName = null))),
				snackbarHostState = SnackbarHostState(),
				onBack = {},
				onOpenInMaps = {},
				onDelete = {},
				onRename = { _, _ -> },
				olderThan = { emptyMap() },
				onDeleteBefore = {},
				onDeleteAll = {},
			)
		}

		assertLeftOf(icon("Delete all locations"), text("Recorded locations"))
		assertLeftOf(text("Recorded locations"), icon("Back"))
	}

	// a turn is clockwise whatever the layout direction
	@Test
	fun rotateIconsDoNotMirror() {
		assertFalse(anticlockwiseIcon.autoMirror)
		assertFalse(clockwiseIcon.autoMirror)
	}
}
