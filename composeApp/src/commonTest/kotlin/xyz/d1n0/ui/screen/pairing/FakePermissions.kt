package xyz.d1n0.ui.screen.pairing

import dev.icerock.moko.permissions.Permission
import dev.icerock.moko.permissions.PermissionState
import dev.icerock.moko.permissions.PermissionsController

/** The system's side of the permissions: what is granted, and how the user answers a prompt. */
internal class FakePermissions {
	private val states = mutableMapOf<Permission, PermissionState>()

	/** What the prompt for a permission throws, it is granted without one. */
	val refusals = mutableMapOf<Permission, Exception>()

	/** Every permission the app showed a prompt for, in order. */
	val prompted = mutableListOf<Permission>()

	operator fun get(permission: Permission): PermissionState = states[permission] ?: PermissionState.NotDetermined

	operator fun set(permission: Permission, state: PermissionState) {
		states[permission] = state
	}

	fun prompt(permission: Permission) {
		prompted += permission
		refusals[permission]?.let { throw it }
		states[permission] = PermissionState.Granted
	}
}

/**
 * [FakePermissions] as moko's controller. Made per platform: moko's interface has a member on
 * Android that common code can't implement.
 */
internal expect fun FakePermissions.asController(): PermissionsController
