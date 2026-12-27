package com.doctorlestrange.turndevon

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.UserManager
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.doctorlestrange.turndevon.data.AndroidDeveloperOptionsGateway
import com.doctorlestrange.turndevon.data.DeveloperOptionsGateway
import com.doctorlestrange.turndevon.data.DeveloperSystemSnapshot
import com.doctorlestrange.turndevon.data.SettingsLaunchResult
import com.doctorlestrange.turndevon.data.ToggleResult
import com.doctorlestrange.turndevon.ui.DevModeEvent
import com.doctorlestrange.turndevon.ui.DevModeScreen
import com.doctorlestrange.turndevon.ui.DevModeViewModel
import com.doctorlestrange.turndevon.ui.theme.DevModeTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class DevModeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // --- Real AndroidDeveloperOptionsGateway tests ---

    @Test
    fun `real gateway reads and toggles Settings Global when permission granted`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = shadowOf(app)
        shadowApp.grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        Settings.Global.putInt(app.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0)
        Settings.Global.putInt(app.contentResolver, Settings.Global.ADB_ENABLED, 1)

        val gateway = AndroidDeveloperOptionsGateway(app)
        val initial = gateway.readSnapshot()
        assertFalse(initial.isDeveloperModeEnabled)
        assertTrue(initial.hasWriteSecureSettings)
        assertFalse(initial.isDisallowedByPolicy)
        assertTrue(initial.isAdbEnabled)
        assertTrue(initial.canToggleDirectly)
        assertEquals(app.packageName, initial.packageName)

        val enableOutcome = gateway.toggleAndRead(true)
        assertEquals(ToggleResult.Success(true), enableOutcome.result)
        assertTrue(enableOutcome.snapshot.isDeveloperModeEnabled)
        assertEquals(
            1,
            Settings.Global.getInt(app.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0),
        )

        val disableOutcome = gateway.toggleAndRead(false)
        assertEquals(ToggleResult.Success(false), disableOutcome.result)
        assertFalse(disableOutcome.snapshot.isDeveloperModeEnabled)
        assertEquals(
            0,
            Settings.Global.getInt(app.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0),
        )
    }

    @Test
    fun `real gateway refuses write when WRITE_SECURE_SETTINGS missing`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).denyPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        Settings.Global.putInt(app.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0)

        val gateway = AndroidDeveloperOptionsGateway(app)
        val result = gateway.setDeveloperModeEnabled(true)
        assertEquals(ToggleResult.PermissionRequired, result)
        assertEquals(
            0,
            Settings.Global.getInt(app.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0),
        )
    }

    @Test
    fun `real gateway detects DISALLOW_DEBUGGING_FEATURES restriction`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        val userManager = app.getSystemService(UserManager::class.java)
        shadowOf(userManager).setUserRestriction(
            android.os.Process.myUserHandle(),
            UserManager.DISALLOW_DEBUGGING_FEATURES,
            true,
        )

        val gateway = AndroidDeveloperOptionsGateway(app)
        val snapshot = gateway.readSnapshot()
        assertTrue(snapshot.isDisallowedByPolicy)
        assertFalse(snapshot.canToggleDirectly)
        assertEquals(ToggleResult.RestrictedByPolicy, gateway.setDeveloperModeEnabled(true))
    }

    @Test
    fun `real gateway observes changes and unregisters idempotently`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val gateway = AndroidDeveloperOptionsGateway(app)
        var changes = 0
        val unregister = gateway.observeChanges { changes++ }

        val devUri = Settings.Global.getUriFor(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
        app.contentResolver.notifyChange(devUri, null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("Expected observer to fire at least once", changes >= 1)

        val countAfterUnregister = changes
        unregister()
        unregister() // must be safe to call twice
        app.contentResolver.notifyChange(devUri, null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(countAfterUnregister, changes)
    }

    @Test
    fun `command builders handle blank package names safely`() {
        assertEquals("", DeveloperSystemSnapshot.buildAdbGrantCommand(""))
        assertEquals("", DeveloperSystemSnapshot.buildAdbGrantCommand("   "))
        assertEquals("", DeveloperSystemSnapshot.buildAdbRevokeCommand(""))
        assertEquals(
            "adb shell pm grant com.doctorlestrange.turndevon android.permission.WRITE_SECURE_SETTINGS",
            DeveloperSystemSnapshot.buildAdbGrantCommand("com.doctorlestrange.turndevon"),
        )
        assertEquals(
            "adb shell pm revoke com.doctorlestrange.turndevon android.permission.WRITE_SECURE_SETTINGS",
            DeveloperSystemSnapshot.buildAdbRevokeCommand("com.doctorlestrange.turndevon"),
        )
    }

    @Test
    fun `real gateway clears stale Settings task only for developer settings`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val gateway = AndroidDeveloperOptionsGateway(app)

        assertEquals(SettingsLaunchResult.Opened, gateway.openDeveloperSettings())
        val devIntent = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, devIntent.action)
        assertTrue((devIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertTrue((devIntent.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK) != 0)

        assertEquals(SettingsLaunchResult.Opened, gateway.openAboutPhoneSettings())
        val aboutIntent = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_DEVICE_INFO_SETTINGS, aboutIntent.action)
        assertTrue((aboutIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertEquals(0, aboutIntent.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK)

        assertEquals(SettingsLaunchResult.Opened, gateway.openSystemSettings())
        val settingsIntent = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_SETTINGS, settingsIntent.action)
        assertTrue((settingsIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertEquals(0, settingsIntent.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }

    @Test
    fun `disabled developer settings component helper matches only disabled stub`() {
        assertTrue(
            AndroidDeveloperOptionsGateway.isDisabledDeveloperSettingsComponent(
                "com.android.settings.development.DevelopmentSettingsDisabledActivity",
            ),
        )
        assertFalse(
            AndroidDeveloperOptionsGateway.isDisabledDeveloperSettingsComponent(
                "com.android.settings.Settings\$DevelopmentSettingsDashboardActivity",
            ),
        )
        assertFalse(AndroidDeveloperOptionsGateway.isDisabledDeveloperSettingsComponent(null))
        assertFalse(AndroidDeveloperOptionsGateway.isDisabledDeveloperSettingsComponent(""))
    }

    @Test
    fun `real gateway syncs Settings instead of launching disabled stub when dev mode is enabled`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = shadowOf(app.packageManager)
        val stubComponent = ComponentName(
            "com.android.settings",
            "com.android.settings.development.DevelopmentSettingsDisabledActivity",
        )
        shadowPm.addActivityIfNotPresent(stubComponent)
        shadowPm.addIntentFilterForActivity(
            stubComponent,
            IntentFilter(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            },
        )
        Settings.Global.putInt(app.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1)

        val gateway = AndroidDeveloperOptionsGateway(app)
        val result = gateway.openDeveloperSettings()

        assertEquals(SettingsLaunchResult.NeedsSystemSync, result)
        val started = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_DEVICE_INFO_SETTINGS, started.action)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK) != 0)
    }

    @Test
    fun `real gateway keeps normal developer settings launch when dashboard activity is enabled`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = shadowOf(app.packageManager)
        val dashboardComponent = ComponentName(
            "com.android.settings",
            "com.android.settings.Settings\$DevelopmentSettingsDashboardActivity",
        )
        shadowPm.addActivityIfNotPresent(dashboardComponent)
        shadowPm.addIntentFilterForActivity(
            dashboardComponent,
            IntentFilter(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            },
        )
        Settings.Global.putInt(app.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1)

        val gateway = AndroidDeveloperOptionsGateway(app)
        val result = gateway.openDeveloperSettings()

        assertEquals(SettingsLaunchResult.Opened, result)
        val started = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, started.action)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK) != 0)
    }

    // --- ViewModel tests ---

    @Test
    fun `toggle enables and disables when permission is granted`() = runTest {
        val fake = FakeGateway(
            isDevEnabled = false,
            hasPermission = true,
            isRestricted = false,
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isDeveloperModeEnabled)
        assertTrue(viewModel.uiState.value.canToggleDirectly)

        viewModel.onToggleRequested()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isDeveloperModeEnabled)
        assertEquals(DevModeEvent.HapticToggle(true), viewModel.events.first())

        viewModel.onToggleRequested()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isDeveloperModeEnabled)
        assertEquals(DevModeEvent.HapticToggle(false), viewModel.events.first())
    }

    @Test
    fun `double tap while updating only executes one write`() = runTest {
        val fake = FakeGateway(isDevEnabled = false, hasPermission = true)
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        viewModel.onToggleRequested()
        viewModel.onToggleRequested() // should be ignored while isUpdating
        advanceUntilIdle()

        assertEquals(1, fake.setCalls)
        assertTrue(viewModel.uiState.value.isDeveloperModeEnabled)
    }

    @Test
    fun `toggle before initial load is safely ignored`() = runTest {
        val fake = FakeGateway(isDevEnabled = false, hasPermission = true)
        val viewModel = DevModeViewModel(fake, testDispatcher)
        // Intentionally do not advanceUntilIdle() yet
        viewModel.onToggleRequested()
        advanceUntilIdle()
        assertEquals(0, fake.setCalls)
    }

    @Test
    fun `toggle without permission does not fake state and opens setup sheet`() = runTest {
        val fake = FakeGateway(
            isDevEnabled = false,
            hasPermission = false,
            isRestricted = false,
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        viewModel.onToggleRequested()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isDeveloperModeEnabled)
        assertTrue(viewModel.uiState.value.isSheetVisible)
        assertEquals(DevModeEvent.HapticWarning, viewModel.events.first())
    }

    @Test
    fun `toggle blocked by policy stays honest and reports restriction`() = runTest {
        val fake = FakeGateway(
            isDevEnabled = false,
            hasPermission = true,
            isRestricted = true,
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        viewModel.onToggleRequested()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isDeveloperModeEnabled)
        assertFalse(viewModel.uiState.value.canToggleDirectly)
        assertEquals(DevModeEvent.HapticWarning, viewModel.events.first())
        assertEquals(
            DevModeEvent.ShowMessage(R.string.msg_toggle_blocked_by_policy),
            viewModel.events.first(),
        )
    }

    @Test
    fun `system rejecting write snaps state back to real value`() = runTest {
        val fake = FakeGateway(
            isDevEnabled = false,
            hasPermission = true,
            rejectWrites = true,
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        viewModel.onToggleRequested()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isDeveloperModeEnabled)
        assertEquals(DevModeEvent.HapticWarning, viewModel.events.first())
        assertEquals(
            DevModeEvent.ShowMessage(
                messageRes = R.string.msg_toggle_rejected_by_system,
                offerAboutPhoneAction = true,
            ),
            viewModel.events.first(),
        )
    }

    @Test
    fun `about phone fallback opens system settings and handles total unavailability`() = runTest {
        val fallbackFake = FakeGateway(
            aboutPhoneResult = SettingsLaunchResult.Unavailable,
            systemSettingsResult = SettingsLaunchResult.Opened,
        )
        val fallbackVm = DevModeViewModel(fallbackFake, testDispatcher)
        advanceUntilIdle()

        fallbackVm.openAboutPhoneSettings()
        assertEquals(1, fallbackFake.openAboutPhoneCalls)
        assertEquals(1, fallbackFake.openSystemSettingsCalls)
        assertEquals(
            DevModeEvent.ShowMessage(R.string.msg_about_phone_unavailable),
            fallbackVm.events.first(),
        )

        val unavailableFake = FakeGateway(
            aboutPhoneResult = SettingsLaunchResult.Unavailable,
            systemSettingsResult = SettingsLaunchResult.Unavailable,
        )
        val unavailableVm = DevModeViewModel(unavailableFake, testDispatcher)
        advanceUntilIdle()

        unavailableVm.openAboutPhoneSettings()
        assertEquals(
            DevModeEvent.ShowMessage(R.string.msg_settings_unavailable),
            unavailableVm.events.first(),
        )
    }

    @Test
    fun `open developer settings unavailable offers about phone action`() = runTest {
        val fake = FakeGateway(
            devSettingsResult = SettingsLaunchResult.Unavailable,
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        viewModel.openDeveloperSettings()

        assertEquals(
            DevModeEvent.ShowMessage(
                messageRes = R.string.msg_dev_settings_unavailable,
                offerAboutPhoneAction = true,
            ),
            viewModel.events.first(),
        )
    }

    @Test
    fun `open developer settings waits for in-flight toggle and coalesces duplicate taps`() = runTest {
        val fake = FakeGateway(
            isDevEnabled = false,
            hasPermission = true,
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        viewModel.onToggleRequested()
        viewModel.openDeveloperSettings()
        viewModel.openDeveloperSettings()
        assertEquals(0, fake.openDevSettingsCalls)

        advanceUntilIdle()

        assertTrue(fake.isDevEnabled)
        assertEquals(1, fake.openDevSettingsCalls)
        assertEquals(true, fake.devEnabledWhenSettingsOpened)
    }

    @Test
    fun `open developer settings reports sync message when Settings stub is stale`() = runTest {
        val fake = FakeGateway(
            isDevEnabled = true,
            devSettingsResult = SettingsLaunchResult.NeedsSystemSync,
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        viewModel.openDeveloperSettings()

        assertEquals(
            DevModeEvent.ShowMessage(messageRes = R.string.msg_dev_settings_syncing),
            viewModel.events.first(),
        )
    }

    @Test
    fun `copy failure emits warning and error message`() = runTest {
        val fake = FakeGateway()
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        viewModel.onCopyFailed()
        assertEquals(DevModeEvent.HapticWarning, viewModel.events.first())
        assertEquals(
            DevModeEvent.ShowMessage(R.string.msg_copy_failed),
            viewModel.events.first(),
        )
    }

    @Test
    fun `unexpected exception during toggle always clears updating state`() = runTest {
        val fake = FakeGateway(
            isDevEnabled = false,
            hasPermission = true,
            throwOnToggle = true,
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        viewModel.onToggleRequested()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isUpdating)
        assertFalse(viewModel.uiState.value.showBusyIndicator)
        assertFalse(viewModel.uiState.value.isDeveloperModeEnabled)
        assertEquals(DevModeEvent.HapticWarning, viewModel.events.first())
        assertEquals(
            DevModeEvent.ShowMessage(
                messageRes = R.string.msg_toggle_rejected_by_system,
                offerAboutPhoneAction = true,
            ),
            viewModel.events.first(),
        )
    }

    @Test
    fun `unexpected exception during refresh emits readable error without crashing`() = runTest {
        val fake = FakeGateway(throwOnRead = true)
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.hasLoadedOnce)
        assertEquals(
            DevModeEvent.ShowMessage(R.string.msg_read_state_failed),
            viewModel.events.first(),
        )
    }

    @Test
    fun `blank command copy is ignored`() = runTest {
        val fake = FakeGateway()
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        viewModel.onCommandCopied("")
        viewModel.onCommandCopied("   ")
        assertEquals(null, viewModel.uiState.value.lastCopiedCommand)
    }

    @Test
    fun `onResume refreshes state after initial load`() = runTest {
        val fake = FakeGateway(isDevEnabled = false, hasPermission = false)
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isDeveloperModeEnabled)
        assertFalse(viewModel.uiState.value.hasWriteSecureSettings)

        fake.isDevEnabled = true
        fake.hasPermission = true
        viewModel.onResume()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isDeveloperModeEnabled)
        assertTrue(viewModel.uiState.value.hasWriteSecureSettings)
    }

    // --- Compose UI tests ---

    @Test
    fun `screen renders ready state and toggles cleanly`() = runTest {
        val fake = FakeGateway(
            isDevEnabled = false,
            hasPermission = true,
            isRestricted = false,
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        composeRule.setContent {
            DevModeTheme {
                DevModeScreen(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Disabled").assertIsDisplayed()
        composeRule.onNodeWithTag("open_dev_settings_button").assertIsDisplayed()
        composeRule.onNodeWithTag("setup_required_card").assertDoesNotExist()

        composeRule.onNodeWithTag("dev_mode_toggle").performClick()
        advanceUntilIdle()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Enabled").assertIsDisplayed()
        assertTrue(fake.isDevEnabled)

        composeRule.onNodeWithTag("open_dev_settings_button").performClick()
        assertEquals(1, fake.openDevSettingsCalls)
    }

    @Test
    fun `screen shows inline setup card and opens sheet on toggle when permission missing`() = runTest {
        val fake = FakeGateway(
            isDevEnabled = false,
            hasPermission = false,
            packageName = "com.doctorlestrange.turndevon",
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        composeRule.setContent {
            DevModeTheme {
                DevModeScreen(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("setup_required_card").assertIsDisplayed()
        composeRule
            .onNodeWithText(
                "adb shell pm grant com.doctorlestrange.turndevon android.permission.WRITE_SECURE_SETTINGS",
            )
            .assertIsDisplayed()

        composeRule.onNodeWithTag("dev_mode_toggle").performClick()
        advanceUntilIdle()
        composeRule.waitForIdle()

        assertTrue(viewModel.uiState.value.isSheetVisible)
        assertFalse(viewModel.uiState.value.isDeveloperModeEnabled)
        composeRule.onNodeWithText("Status & Access").assertIsDisplayed()
    }

    @Test
    fun `screen shows policy restricted card when disallowed by device policy`() = runTest {
        val fake = FakeGateway(
            isDevEnabled = false,
            hasPermission = true,
            isRestricted = true,
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        composeRule.setContent {
            DevModeTheme {
                DevModeScreen(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Restricted").assertIsDisplayed()
        composeRule.onNodeWithTag("policy_restricted_card").assertIsDisplayed()
        composeRule.onNodeWithTag("setup_required_card").assertDoesNotExist()
    }

    @Test
    fun `setup card hides command block when package name is blank`() = runTest {
        val fake = FakeGateway(
            isDevEnabled = false,
            hasPermission = false,
            packageName = "",
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        composeRule.setContent {
            DevModeTheme {
                DevModeScreen(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("setup_required_card").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_copy_command_button").assertDoesNotExist()
        composeRule.onNodeWithTag("inline_about_phone_button").assertIsDisplayed()
    }

    @Test
    fun `screen renders cleanly in RTL layout when enabled`() = runTest {
        val fake = FakeGateway(
            isDevEnabled = true,
            hasPermission = true,
        )
        val viewModel = DevModeViewModel(fake, testDispatcher)
        advanceUntilIdle()

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                DevModeTheme {
                    DevModeScreen(viewModel = viewModel)
                }
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule.onNodeWithTag("dev_mode_toggle").getUnclippedBoundsInRoot()
        assertTrue("Expected positive toggle bounds in RTL", bounds.right > bounds.left)
        composeRule.onNodeWithText("Enabled").assertIsDisplayed()
    }

    private class FakeGateway(
        var isDevEnabled: Boolean = false,
        var hasPermission: Boolean = false,
        var isRestricted: Boolean = false,
        var isAdbEnabled: Boolean = false,
        var packageName: String = "com.doctorlestrange.turndevon",
        var rejectWrites: Boolean = false,
        var throwOnToggle: Boolean = false,
        var throwOnRead: Boolean = false,
        var devSettingsResult: SettingsLaunchResult = SettingsLaunchResult.Opened,
        var aboutPhoneResult: SettingsLaunchResult = SettingsLaunchResult.Opened,
        var systemSettingsResult: SettingsLaunchResult = SettingsLaunchResult.Opened,
    ) : DeveloperOptionsGateway {
        var setCalls = 0
        var openDevSettingsCalls = 0
        var devEnabledWhenSettingsOpened: Boolean? = null
        var openAboutPhoneCalls = 0
        var openSystemSettingsCalls = 0

        override fun readSnapshot(): DeveloperSystemSnapshot {
            if (throwOnRead) throw RuntimeException("Simulated read failure")
            return DeveloperSystemSnapshot(
                isDeveloperModeEnabled = isDevEnabled,
                hasWriteSecureSettings = hasPermission,
                isDisallowedByPolicy = isRestricted,
                isAdbEnabled = isAdbEnabled,
                packageName = packageName,
            )
        }

        override fun setDeveloperModeEnabled(enabled: Boolean): ToggleResult {
            setCalls++
            if (throwOnToggle) throw RuntimeException("Simulated write failure")
            if (isRestricted) return ToggleResult.RestrictedByPolicy
            if (!hasPermission) return ToggleResult.PermissionRequired
            if (rejectWrites) return ToggleResult.RejectedBySystem(actualEnabled = isDevEnabled)
            isDevEnabled = enabled
            return ToggleResult.Success(isDevEnabled)
        }

        override fun openDeveloperSettings(): SettingsLaunchResult {
            openDevSettingsCalls++
            devEnabledWhenSettingsOpened = isDevEnabled
            return devSettingsResult
        }

        override fun openAboutPhoneSettings(): SettingsLaunchResult {
            openAboutPhoneCalls++
            return aboutPhoneResult
        }

        override fun openSystemSettings(): SettingsLaunchResult {
            openSystemSettingsCalls++
            return systemSettingsResult
        }

        override fun observeChanges(onChanged: () -> Unit): () -> Unit = {}
    }
}
