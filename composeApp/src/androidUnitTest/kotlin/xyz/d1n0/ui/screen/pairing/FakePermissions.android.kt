package xyz.d1n0.ui.screen.pairing

import androidx.activity.ComponentActivity
import dev.icerock.moko.permissions.Permission
import dev.icerock.moko.permissions.PermissionState
import dev.icerock.moko.permissions.PermissionsController

internal actual fun FakePermissions.asController(): PermissionsController = object : PermissionsController {
	override suspend fun providePermission(permission: Permission) = prompt(permission)
	override suspend fun isPermissionGranted(permission: Permission) = get(permission) == PermissionState.Granted
	override suspend fun getPermissionState(permission: Permission) = get(permission)
	override fun openAppSettings() = Unit
	override fun bind(activity: ComponentActivity) = Unit
}
