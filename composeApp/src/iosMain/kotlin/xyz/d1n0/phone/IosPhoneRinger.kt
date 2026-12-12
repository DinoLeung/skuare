package xyz.d1n0.phone

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioPlayerDelegateProtocol
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryOptionDuckOthers
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionPortOverrideSpeaker
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.AudioToolbox.AudioServicesPlaySystemSound
import platform.AudioToolbox.kSystemSoundID_Vibrate
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.darwin.NSObject
import xyz.d1n0.Log
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration.Companion.milliseconds

/**
 * Rings with the audio session from "Device findings" in research/ios-app-plan.md, the set up that
 * started playback in a Bluetooth-woken app, locked, in silent mode and after a force quit:
 * `.playAndRecord` with `.defaultToSpeaker` and `.duckOthers`, haptics allowed while recording, and
 * the output kept on the speaker, also after a route change. It needs `audio` in
 * `UIBackgroundModes`. Other playback is ducked meanwhile, the ringing follows the media volume.
 *
 * Only type-checked so far (no device), so [isSupported] stays false until it has rung on a phone,
 * decided in issue #45. The notification with Stop is [IosRingingNotification]'s.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosPhoneRinger : PhoneRinger {
	private val log = Log

	override val isSupported = false

	/** iOS has no public API to raise the system volume, forceMaxVolume plays the same way. */
	override val canForceMaxVolume = false

	override suspend fun ring(sound: ByteArray, forceMaxVolume: Boolean, vibrate: Boolean) {
		val player = player(sound)
		val session = AVAudioSession.sharedInstance()
		val center = NSNotificationCenter.defaultCenter
		var routeChanges: Any? = null
		try {
			attempt("Setting the audio session category") {
				session.setCategory(
					AVAudioSessionCategoryPlayAndRecord,
					withOptions = AVAudioSessionCategoryOptionDefaultToSpeaker or AVAudioSessionCategoryOptionDuckOthers,
					error = it,
				)
			}
			// vibration doesn't play with .playAndRecord without it
			attempt("Allowing haptics") { session.setAllowHapticsAndSystemSoundsDuringRecording(true, it) }
			attempt("Activating the audio session") { session.setActive(true, it) }
			routeToSpeaker(session)
			// headphones plugged in or connected meanwhile would take the sound off the speaker
			routeChanges = center.addObserverForName(AVAudioSessionRouteChangeNotification, session, null) {
				routeToSpeaker(session)
			}
			coroutineScope {
				if (vibrate) launch { vibrateUntilCancelled() }
				playUntilCancelledOrFailed(player)
			}
		} finally {
			player.stop()
			routeChanges?.let { center.removeObserver(it) }
			// lets ducked playback, e.g. music, go back to its volume
			session.setActive(false, AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, null)
		}
	}

	/** Whether [AVAudioPlayer] opens [sound] as audio, it reads the format then. */
	override suspend fun canPlay(sound: ByteArray): Boolean =
		try {
			player(sound)
			true
		} catch (e: Exception) {
			log.i { "Can't play the picked sound: ${e.message}" }
			false
		}

	/** A player that loops [sound] at full player volume, the system volume still applies. */
	private fun player(sound: ByteArray): AVAudioPlayer = memScoped {
		val error = alloc<ObjCObjectVar<NSError?>>()
		val player = AVAudioPlayer(data = sound.toNSData(), error = error.ptr)
		error.value?.let { throw IllegalArgumentException("Can't open the sound: ${it.localizedDescription}") }
		player.numberOfLoops = -1
		player.volume = 1f
		check(player.prepareToPlay()) { "Can't prepare the sound" }
		player
	}

	/**
	 * Starts [player] and suspends until cancelled. A decode error ends it with an exception instead
	 * of leaving the phone silent while it looks like ringing: [PhoneFinder] falls back to the
	 * built-in tone.
	 */
	private suspend fun playUntilCancelledOrFailed(player: AVAudioPlayer) {
		suspendCancellableCoroutine<Unit> { continuation ->
			val delegate = PlayerDelegate { error ->
				if (continuation.isActive) {
					continuation.resumeWithException(IllegalStateException("Playback failed: ${error?.localizedDescription}"))
				}
			}
			// the player holds its delegate weakly, the continuation keeps it alive until done
			player.delegate = delegate
			continuation.invokeOnCancellation { delegate.onError = {} }
			check(player.play()) { "Playback didn't start" }
		}
	}

	/** The system vibration lasts about 0.4 s, repeated like Android's off, on, off pattern. */
	private suspend fun vibrateUntilCancelled() {
		while (true) {
			AudioServicesPlaySystemSound(kSystemSoundID_Vibrate.convert())
			delay(VIBRATION_INTERVAL)
		}
	}

	/** A failed override mustn't stop the ringing, it plays on the current route then. */
	private fun routeToSpeaker(session: AVAudioSession) {
		runCatching { attempt("Routing to the speaker") { session.overrideOutputAudioPort(AVAudioSessionPortOverrideSpeaker, it) } }
			.onFailure { log.w { it.message.orEmpty() } }
	}

	/** Runs an Objective-C call that reports failure with false and an NSError, throws on failure. */
	private fun attempt(action: String, call: (CPointer<ObjCObjectVar<NSError?>>) -> Boolean) = memScoped {
		val error = alloc<ObjCObjectVar<NSError?>>()
		check(call(error.ptr)) { "$action failed: ${error.value?.localizedDescription}" }
	}

	private class PlayerDelegate(var onError: (NSError?) -> Unit) : NSObject(), AVAudioPlayerDelegateProtocol {
		override fun audioPlayerDecodeErrorDidOccur(player: AVAudioPlayer, error: NSError?) {
			onError(error)
		}
	}

	private companion object {
		val VIBRATION_INTERVAL = 1400.milliseconds
	}
}
