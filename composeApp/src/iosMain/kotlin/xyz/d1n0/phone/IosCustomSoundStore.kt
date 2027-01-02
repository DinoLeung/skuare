package xyz.d1n0.phone

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDataWritingAtomic
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.writeToURL

/**
 * Keeps the copy in Application Support/find_phone/custom.<ext>, like AndroidCustomSoundStore. The
 * folder is excluded from backups, a ringtone can be large and the user still has the original.
 *
 * Only type-checked so far (no device).
 */
@OptIn(ExperimentalForeignApi::class)
class IosCustomSoundStore : CustomSoundStore {
	private val files = NSFileManager.defaultManager

	override suspend fun save(bytes: ByteArray, extension: String) = withContext(Dispatchers.IO) {
		val directory = directory()
		val target = checkNotNull(directory.URLByAppendingPathComponent(if (extension.isEmpty()) NAME else "$NAME.$extension"))
		// atomic: written to a temporary file and moved over the old copy, which stays if this fails
		check(bytes.toNSData().writeToURL(target, NSDataWritingAtomic, null)) { "Couldn't store the sound" }
		// only one copy, the one just written, an older one may have another extension. By name, the
		// listing can give /private/var/... paths for a /var/... folder.
		copies(directory).filter { it.lastPathComponent != target.lastPathComponent }.forEach { files.removeItemAtURL(it, null) }
	}

	override suspend fun load(): ByteArray? = withContext(Dispatchers.IO) {
		copies(directory()).firstOrNull()?.let { NSData.dataWithContentsOfURL(it)?.toByteArray() }
	}

	override suspend fun exists(): Boolean = withContext(Dispatchers.IO) { copies(directory()).isNotEmpty() }

	override suspend fun delete() {
		withContext(Dispatchers.IO) { copies(directory()).forEach { files.removeItemAtURL(it, null) } }
	}

	/** Created on first use and excluded from backups then. */
	private fun directory(): NSURL {
		val support = files.URLForDirectory(
			directory = NSApplicationSupportDirectory,
			inDomain = NSUserDomainMask,
			appropriateForURL = null,
			create = true,
			error = null,
		)
		val directory = checkNotNull(support?.URLByAppendingPathComponent(DIRECTORY)) { "Application Support not found" }
		if (!files.fileExistsAtPath(checkNotNull(directory.path))) {
			check(files.createDirectoryAtURL(directory, withIntermediateDirectories = true, attributes = null, error = null)) {
				"Couldn't create the sound folder"
			}
			directory.setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
		}
		return directory
	}

	private fun copies(directory: NSURL): List<NSURL> =
		files.contentsOfDirectoryAtURL(directory, includingPropertiesForKeys = null, options = 0u, error = null)
			.orEmpty()
			.filterIsInstance<NSURL>()
			.filter { it.lastPathComponent == NAME || it.lastPathComponent?.startsWith("$NAME.") == true }

	private companion object {
		const val DIRECTORY = "find_phone"
		const val NAME = "custom"
	}
}
