package xyz.d1n0.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSFileHandle
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLFileSizeKey
import platform.Foundation.fileHandleForReadingFromURL
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTTypeAudio
import platform.darwin.NSObject
import xyz.d1n0.phone.PickedAudio
import xyz.d1n0.phone.toByteArray

/**
 * The system document picker for audio, Files and the providers in it. With asCopy it hands over a
 * temporary copy, so no security-scoped access is needed, and the app makes its own copy from it.
 * Not MPMediaPickerController: songs that are DRM protected or only in iCloud have no readable file.
 *
 * Only type-checked so far (no device). The Sound row it opens stays hidden with the Find phone card
 * until IosPhoneRinger is supported.
 */
@Composable
actual fun rememberAudioFilePicker(onPicked: (load: suspend () -> PickedAudio) -> Unit): (() -> Unit)? {
	val viewController = LocalUIViewController.current
	val currentOnPicked by rememberUpdatedState(onPicked)
	// the picker holds its delegate weakly, remembered here for as long as the screen shows
	val delegate = remember { PickerDelegate { url -> currentOnPicked { pickedAudio(url) } } }
	return remember(viewController, delegate) {
		{
			val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeAudio), asCopy = true)
			picker.delegate = delegate
			picker.allowsMultipleSelection = false
			viewController.presentViewController(picker, animated = true, completion = null)
		}
	}
}

private class PickerDelegate(private val onPicked: (NSURL) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
	override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
		(didPickDocumentsAtURLs.firstOrNull() as? NSURL)?.let(onPicked)
	}
}

/** Reads the size off the main thread, the copy can be on a slow volume. */
@OptIn(ExperimentalForeignApi::class)
private suspend fun pickedAudio(url: NSURL): PickedAudio {
	val size = withContext(Dispatchers.IO) {
		(url.resourceValuesForKeys(listOf(NSURLFileSizeKey), null)?.get(NSURLFileSizeKey) as? NSNumber)?.longLongValue
	}
	return PickedAudio(
		displayName = url.lastPathComponent.orEmpty(),
		sizeBytes = size,
		read = { maxBytes ->
			withContext(Dispatchers.IO) {
				// at most maxBytes, NSData(contentsOfURL:) would read the whole file
				val handle = checkNotNull(NSFileHandle.fileHandleForReadingFromURL(url, null)) { "Couldn't open the picked file" }
				try {
					checkNotNull(handle.readDataUpToLength(maxBytes.toULong(), null)) { "Couldn't read the picked file" }.toByteArray()
				} finally {
					handle.closeAndReturnError(null)
				}
			}
		},
	)
}
