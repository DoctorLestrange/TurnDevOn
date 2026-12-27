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
    data object NeedsSystemSync : SettingsLaunchResult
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

    override fun openDeveloperSettings(): SettingsLaunchResult {
        val devIntent = buildSettingsIntent(
            action = Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
            clearTask = true,
        )
        val isDevEnabled = readGlobalFlag(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
        val resolvedInfo = runCatching {
            appContext.packageManager.resolveActivity(devIntent, 0)?.activityInfo
        }.getOrNull()

        // AOSP & OEM Settings (e.g. Android 12 Moto My UX) declare
        // Settings$DevelopmentSettingsDashboardActivity android:enabled="false" and only toggle
        // it back on inside SettingsActivity.doUpdateTilesList(). After TurnDevOn sets
        // DEVELOPMENT_SETTINGS_ENABLED = 1 externally, ACTION_APPLICATION_DEVELOPMENT_SETTINGS
        // can still resolve to DevelopmentSettingsDisabledActivity, which toasts
        // "Please enable developer options first." and exits immediately.
        if (isDevEnabled && isDisabledDeveloperSettingsComponent(resolvedInfo?.name)) {
            val resolvedPackage = resolvedInfo?.packageName
            if (!resolvedPackage.isNullOrBlank()) {
                val subSettingsIntent = Intent().apply {
                    setClassName(resolvedPackage, "$resolvedPackage.SubSettings")
                    putExtra(EXTRA_SHOW_FRAGMENT, DEVELOPMENT_SETTINGS_FRAGMENT)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                val subSettingsInfo = runCatching {
                    appContext.packageManager.resolveActivity(subSettingsIntent, 0)?.activityInfo
                }.getOrNull()
                if (subSettingsInfo?.exported == true && tryStartActivity(subSettingsIntent)) {
                    return SettingsLaunchResult.Opened
                }
            }

            // Force a fresh SettingsActivity instance so doUpdateTilesList() runs and re-enables
            // Settings$DevelopmentSettingsDashboardActivity in PackageManager.
            if (tryStartActivity(buildSettingsIntent(Settings.ACTION_DEVICE_INFO_SETTINGS, clearTask = true))) {
                return SettingsLaunchResult.NeedsSystemSync
            }
            if (tryStartActivity(buildSettingsIntent(Settings.ACTION_SETTINGS, clearTask = true))) {
                return SettingsLaunchResult.NeedsSystemSync
            }
            return SettingsLaunchResult.Unavailable
        }

        return if (tryStartActivity(devIntent)) {
            SettingsLaunchResult.Opened
        } else {
            SettingsLaunchResult.Unavailable
        }
    }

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
        return if (tryStartActivity(buildSettingsIntent(action, clearTask))) {
            SettingsLaunchResult.Opened
        } else {
            SettingsLaunchResult.Unavailable
        }
    }

    private fun buildSettingsIntent(
        action: String,
        clearTask: Boolean = false,
    ): Intent = Intent(action).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (clearTask) {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
    }

    private fun tryStartActivity(intent: Intent): Boolean =
        try {
            appContext.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }

    companion object {
        private const val EXTRA_SHOW_FRAGMENT = ":settings:show_fragment"
        private const val DEVELOPMENT_SETTINGS_FRAGMENT =
            "com.android.settings.development.DevelopmentSettingsDashboardFragment"

        internal fun isDisabledDeveloperSettingsComponent(className: String?): Boolean =
            !className.isNullOrBlank() && (
                className.endsWith("DevelopmentSettingsDisabledActivity") ||
                    className.contains("Disabled", ignoreCase = true)
                )
    }
}
