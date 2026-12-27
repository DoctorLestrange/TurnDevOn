package com.doctorlestrange.turndevon.data

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Snapshot of the device's real Developer options state and app access capabilities.
 */
data class DeveloperSystemSnapshot(
    val isDeveloperModeEnabled: Boolean,
    val hasWriteSecureSettings: Boolean,
    val isDisallowedByPolicy: Boolean,
    val isAdbEnabled: Boolean,
    val packageName: String,
) {
    val canToggleDirectly: Boolean
        get() = hasWriteSecureSettings && !isDisallowedByPolicy

    val adbGrantCommand: String
        get() = buildAdbGrantCommand(packageName)

    val adbRevokeCommand: String
        get() = buildAdbRevokeCommand(packageName)

    companion object {
        fun buildAdbGrantCommand(packageName: String): String {
            val safePackage = packageName.trim()
            return if (safePackage.isEmpty()) {
                ""
            } else {
                "adb shell pm grant $safePackage android.permission.WRITE_SECURE_SETTINGS"
            }
        }

        fun buildAdbRevokeCommand(packageName: String): String {
            val safePackage = packageName.trim()
            return if (safePackage.isEmpty()) {
                ""
            } else {
                "adb shell pm revoke $safePackage android.permission.WRITE_SECURE_SETTINGS"
            }
        }
    }
}

sealed interface ToggleResult {
    data class Success(val isEnabled: Boolean) : ToggleResult
    data object PermissionRequired : ToggleResult
    data object RestrictedByPolicy : ToggleResult
    data class RejectedBySystem(val actualEnabled: Boolean) : ToggleResult
}

data class ToggleOutcome(
    val result: ToggleResult,
    val snapshot: DeveloperSystemSnapshot,
)

sealed interface SettingsLaunchResult {
    data object Opened : SettingsLaunchResult
    data object Unavailable : SettingsLaunchResult
}

/**
 * Boundary around Android system settings, permissions, and settings navigation intents.
 */
interface DeveloperOptionsGateway {
    fun readSnapshot(): DeveloperSystemSnapshot
    fun setDeveloperModeEnabled(enabled: Boolean): ToggleResult

    /**
     * Performs a toggle and returns the single verified snapshot without duplicate Binder IPC calls.
     */
    fun toggleAndRead(enabled: Boolean): ToggleOutcome {
        val result = setDeveloperModeEnabled(enabled)
        return ToggleOutcome(result = result, snapshot = readSnapshot())
    }

    fun openDeveloperSettings(): SettingsLaunchResult
    fun openAboutPhoneSettings(): SettingsLaunchResult
    fun openSystemSettings(): SettingsLaunchResult
    fun observeChanges(onChanged: () -> Unit): () -> Unit
}

class AndroidDeveloperOptionsGateway(
    context: Context,
) : DeveloperOptionsGateway {

    private val appContext = context.applicationContext
    private val contentResolver = appContext.contentResolver
    private val userManager = appContext.getSystemService(UserManager::class.java)
    private val packageName = appContext.packageName

    override fun readSnapshot(): DeveloperSystemSnapshot {
        return DeveloperSystemSnapshot(
            isDeveloperModeEnabled = readGlobalFlag(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
            hasWriteSecureSettings = hasWriteSecureSettingsPermission(),
            isDisallowedByPolicy = isDebuggingDisallowedByPolicy(),
            isAdbEnabled = readGlobalFlag(Settings.Global.ADB_ENABLED),
            packageName = packageName,
        )
    }

    override fun setDeveloperModeEnabled(enabled: Boolean): ToggleResult =
        toggleAndRead(enabled).result

    override fun toggleAndRead(enabled: Boolean): ToggleOutcome {
        val isRestricted = isDebuggingDisallowedByPolicy()
        val hasPermission = hasWriteSecureSettingsPermission()

        if (isRestricted) {
            return ToggleOutcome(
                result = ToggleResult.RestrictedByPolicy,
                snapshot = DeveloperSystemSnapshot(
                    isDeveloperModeEnabled = readGlobalFlag(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
                    hasWriteSecureSettings = hasPermission,
                    isDisallowedByPolicy = true,
                    isAdbEnabled = readGlobalFlag(Settings.Global.ADB_ENABLED),
                    packageName = packageName,
                ),
            )
        }

        if (!hasPermission) {
            return ToggleOutcome(
                result = ToggleResult.PermissionRequired,
                snapshot = DeveloperSystemSnapshot(
                    isDeveloperModeEnabled = readGlobalFlag(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
                    hasWriteSecureSettings = false,
                    isDisallowedByPolicy = false,
                    isAdbEnabled = readGlobalFlag(Settings.Global.ADB_ENABLED),
                    packageName = packageName,
                ),
            )
        }

        val targetValue = if (enabled) 1 else 0
        var permissionDenied = false
        val writeSucceeded = try {
            Settings.Global.putInt(
                contentResolver,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                targetValue,
            )
        } catch (_: SecurityException) {
            permissionDenied = true
            false
        } catch (_: Exception) {
            false
        }

        // Re-read once so the returned snapshot and result are strictly consistent and never fabricated.
        val actualEnabled = readGlobalFlag(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
        val stillMatchesTarget = !permissionDenied && writeSucceeded && actualEnabled == enabled
        val actualHasPermission = if (stillMatchesTarget) {
            true
        } else {
            hasWriteSecureSettingsPermission()
        }
        val actualDisallowedByPolicy = if (stillMatchesTarget) {
            false
        } else {
            isDebuggingDisallowedByPolicy()
        }
        val snapshot = DeveloperSystemSnapshot(
            isDeveloperModeEnabled = actualEnabled,
            hasWriteSecureSettings = actualHasPermission,
            isDisallowedByPolicy = actualDisallowedByPolicy,
            isAdbEnabled = readGlobalFlag(Settings.Global.ADB_ENABLED),
            packageName = packageName,
        )

        val result = when {
            actualDisallowedByPolicy -> ToggleResult.RestrictedByPolicy
            permissionDenied || !actualHasPermission -> ToggleResult.PermissionRequired
            stillMatchesTarget -> ToggleResult.Success(isEnabled = actualEnabled)
            else -> ToggleResult.RejectedBySystem(actualEnabled = actualEnabled)
        }
        return ToggleOutcome(result = result, snapshot = snapshot)
    }

    override fun openDeveloperSettings(): SettingsLaunchResult =
        launchSettingsAction(
            action = Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
            clearTask = true,
        )

    override fun openAboutPhoneSettings(): SettingsLaunchResult =
        launchSettingsAction(Settings.ACTION_DEVICE_INFO_SETTINGS)

    override fun openSystemSettings(): SettingsLaunchResult =
        launchSettingsAction(Settings.ACTION_SETTINGS)

    override fun observeChanges(onChanged: () -> Unit): () -> Unit {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                onChanged()
            }
        }

        var anyRegistered = false
        val uris = listOfNotNull(
            Settings.Global.getUriFor(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
            Settings.Global.getUriFor(Settings.Global.ADB_ENABLED),
        )
        for (uri in uris) {
            val registered = runCatching {
                contentResolver.registerContentObserver(uri, false, observer)
                true
            }.getOrDefault(false)
            if (registered) {
                anyRegistered = true
            }
        }

        var unregistered = false
        return {
            if (anyRegistered && !unregistered) {
                unregistered = true
                runCatching { contentResolver.unregisterContentObserver(observer) }
            }
        }
    }

    private fun readGlobalFlag(key: String): Boolean =
        runCatching {
            Settings.Global.getInt(contentResolver, key, 0) != 0
        }.getOrDefault(false)

    private fun hasWriteSecureSettingsPermission(): Boolean =
        runCatching {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.WRITE_SECURE_SETTINGS,
            ) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

    private fun isDebuggingDisallowedByPolicy(): Boolean =
        runCatching {
            userManager?.userRestrictions
                ?.getBoolean(UserManager.DISALLOW_DEBUGGING_FEATURES, false) == true
        }.getOrDefault(false)

    private fun launchSettingsAction(
        action: String,
        clearTask: Boolean = false,
    ): SettingsLaunchResult {
        val intent = Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (clearTask) {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
        }
        return try {
            appContext.startActivity(intent)
            SettingsLaunchResult.Opened
        } catch (_: ActivityNotFoundException) {
            SettingsLaunchResult.Unavailable
        } catch (_: SecurityException) {
            SettingsLaunchResult.Unavailable
        } catch (_: Exception) {
            SettingsLaunchResult.Unavailable
        }
    }
}
