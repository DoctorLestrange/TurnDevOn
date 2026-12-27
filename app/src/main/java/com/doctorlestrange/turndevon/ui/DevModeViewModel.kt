package com.doctorlestrange.turndevon.ui

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.doctorlestrange.turndevon.R
import com.doctorlestrange.turndevon.data.DeveloperOptionsGateway
import com.doctorlestrange.turndevon.data.DeveloperSystemSnapshot
import com.doctorlestrange.turndevon.data.SettingsLaunchResult
import com.doctorlestrange.turndevon.data.ToggleOutcome
import com.doctorlestrange.turndevon.data.ToggleResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DevModeUiState(
    val isDeveloperModeEnabled: Boolean = false,
    val hasWriteSecureSettings: Boolean = false,
    val isDisallowedByPolicy: Boolean = false,
    val isAdbEnabled: Boolean = false,
    val packageName: String = "",
    val isUpdating: Boolean = false,
    val showBusyIndicator: Boolean = false,
    val isSheetVisible: Boolean = false,
    val lastCopiedCommand: String? = null,
    val nudgeCounter: Int = 0,
    val hasLoadedOnce: Boolean = false,
) {
    val canToggleDirectly: Boolean
        get() = hasLoadedOnce && hasWriteSecureSettings && !isDisallowedByPolicy

    val adbGrantCommand: String
        get() = DeveloperSystemSnapshot.buildAdbGrantCommand(packageName)

    val adbRevokeCommand: String
        get() = DeveloperSystemSnapshot.buildAdbRevokeCommand(packageName)
}

sealed interface DevModeEvent {
    data class ShowMessage(
        @param:StringRes val messageRes: Int,
        val offerAboutPhoneAction: Boolean = false,
    ) : DevModeEvent

    data class HapticToggle(val enabled: Boolean) : DevModeEvent
    data object HapticWarning : DevModeEvent
}

class DevModeViewModel(
    private val gateway: DeveloperOptionsGateway,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DevModeUiState())
    val uiState: StateFlow<DevModeUiState> = _uiState.asStateFlow()

    private val _events = Channel<DevModeEvent>(Channel.BUFFERED)
    val events: Flow<DevModeEvent> = _events.receiveAsFlow()

    // Serializes reads and writes so asynchronous ContentObserver callbacks never overwrite newer writes.
    private val stateMutex = Mutex()

    private var refreshJob: Job? = null
    private var toggleJob: Job? = null
    private var openDevSettingsJob: Job? = null
    private var pendingRefresh = false
    private var busyIndicatorJob: Job? = null
    private var unregisterObserver: (() -> Unit)? = null
    private var copiedResetJob: Job? = null

    init {
        refresh()
    }

    fun startObserving() {
        if (unregisterObserver != null) return
        unregisterObserver = gateway.observeChanges {
            // Skip redundant refreshes triggered by our own in-flight toggle write.
            if (!_uiState.value.isUpdating) {
                refresh()
            }
        }
    }

    fun stopObserving() {
        unregisterObserver?.invoke()
        unregisterObserver = null
    }

    fun onResume() {
        // Avoid duplicating the initial cold-start load, but never drop a refresh after returning from Settings.
        refresh(rerunIfActive = _uiState.value.hasLoadedOnce)
    }

    fun refresh(rerunIfActive: Boolean = true) {
        // Coalesce overlapping refresh triggers into at most one active + one pending read.
        if (refreshJob?.isActive == true || _uiState.value.isUpdating) {
            if (rerunIfActive) {
                pendingRefresh = true
            }
            return
        }

        refreshJob = viewModelScope.launch {
            do {
                pendingRefresh = false
                try {
                    stateMutex.withLock {
                        val snapshot = withContext(ioDispatcher) { gateway.readSnapshot() }
                        applySnapshot(snapshot)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    _events.trySend(DevModeEvent.ShowMessage(R.string.msg_read_state_failed))
                }
            } while (pendingRefresh && !_uiState.value.isUpdating)
        }
    }

    fun onToggleRequested() {
        val current = _uiState.value
        if (!current.hasLoadedOnce || current.isUpdating) return
        setDeveloperModeEnabled(!current.isDeveloperModeEnabled)
    }

    fun setDeveloperModeEnabled(targetEnabled: Boolean) {
        val current = _uiState.value
        if (!current.hasLoadedOnce || current.isUpdating) return

        // Clear any pending observer refresh because toggleAndRead returns a fresh verified snapshot.
        pendingRefresh = false
        _uiState.update { it.copy(isUpdating = true) }

        // Only reveal a spinner if the system write takes noticeably long (> 180ms).
        busyIndicatorJob?.cancel()
        busyIndicatorJob = viewModelScope.launch {
            delay(180L)
            if (_uiState.value.isUpdating) {
                _uiState.update { it.copy(showBusyIndicator = true) }
            }
        }

        toggleJob = viewModelScope.launch {
            val outcome: ToggleOutcome? = try {
                stateMutex.withLock {
                    withContext(ioDispatcher) {
                        gateway.toggleAndRead(targetEnabled)
                    }.also { completed ->
                        applySnapshot(completed.snapshot)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                busyIndicatorJob?.cancel()
                _uiState.update {
                    it.copy(
                        isUpdating = false,
                        showBusyIndicator = false,
                    )
                }
            }

            if (outcome == null) {
                _uiState.update { it.copy(nudgeCounter = it.nudgeCounter + 1) }
                _events.trySend(DevModeEvent.HapticWarning)
                _events.trySend(
                    DevModeEvent.ShowMessage(
                        messageRes = R.string.msg_toggle_rejected_by_system,
                        offerAboutPhoneAction = !_uiState.value.isDeveloperModeEnabled,
                    ),
                )
                return@launch
            }

            when (val result = outcome.result) {
                is ToggleResult.Success -> {
                    _events.trySend(DevModeEvent.HapticToggle(result.isEnabled))
                }

                ToggleResult.PermissionRequired -> {
                    val sheetAlreadyOpen = _uiState.value.isSheetVisible
                    _uiState.update {
                        it.copy(
                            isSheetVisible = true,
                            nudgeCounter = it.nudgeCounter + 1,
                        )
                    }
                    _events.trySend(DevModeEvent.HapticWarning)
                    if (sheetAlreadyOpen) {
                        _events.trySend(DevModeEvent.ShowMessage(R.string.msg_toggle_access_required))
                    }
                }

                ToggleResult.RestrictedByPolicy -> {
                    _uiState.update { it.copy(nudgeCounter = it.nudgeCounter + 1) }
                    _events.trySend(DevModeEvent.HapticWarning)
                    _events.trySend(DevModeEvent.ShowMessage(R.string.msg_toggle_blocked_by_policy))
                }

                is ToggleResult.RejectedBySystem -> {
                    _uiState.update { it.copy(nudgeCounter = it.nudgeCounter + 1) }
                    _events.trySend(DevModeEvent.HapticWarning)
                    _events.trySend(
                        DevModeEvent.ShowMessage(
                            messageRes = R.string.msg_toggle_rejected_by_system,
                            offerAboutPhoneAction = !outcome.snapshot.isDeveloperModeEnabled,
                        ),
                    )
                }
            }
        }
    }

    fun openDeveloperSettings() {
        val activeToggle = toggleJob
        if (activeToggle?.isActive == true) {
            if (openDevSettingsJob?.isActive == true) return
            openDevSettingsJob = viewModelScope.launch {
                activeToggle.join()
                launchDeveloperSettings()
            }
            return
        }
        launchDeveloperSettings()
    }

    private fun launchDeveloperSettings() {
        when (gateway.openDeveloperSettings()) {
            SettingsLaunchResult.Opened -> Unit
            SettingsLaunchResult.NeedsSystemSync -> {
                _events.trySend(
                    DevModeEvent.ShowMessage(messageRes = R.string.msg_dev_settings_syncing),
                )
            }

            SettingsLaunchResult.Unavailable -> {
                _events.trySend(
                    DevModeEvent.ShowMessage(
                        messageRes = R.string.msg_dev_settings_unavailable,
                        offerAboutPhoneAction = true,
                    ),
                )
            }
        }
    }

    fun openAboutPhoneSettings() {
        when (gateway.openAboutPhoneSettings()) {
            SettingsLaunchResult.Opened,
            SettingsLaunchResult.NeedsSystemSync,
            -> Unit

            SettingsLaunchResult.Unavailable -> {
                when (gateway.openSystemSettings()) {
                    SettingsLaunchResult.Opened,
                    SettingsLaunchResult.NeedsSystemSync,
                    -> {
                        _events.trySend(
                            DevModeEvent.ShowMessage(R.string.msg_about_phone_unavailable),
                        )
                    }

                    SettingsLaunchResult.Unavailable -> {
                        _events.trySend(
                            DevModeEvent.ShowMessage(R.string.msg_settings_unavailable),
                        )
                    }
                }
            }
        }
    }

    fun openSystemSettings() {
        when (gateway.openSystemSettings()) {
            SettingsLaunchResult.Opened,
            SettingsLaunchResult.NeedsSystemSync,
            -> Unit

            SettingsLaunchResult.Unavailable -> {
                _events.trySend(DevModeEvent.ShowMessage(R.string.msg_settings_unavailable))
            }
        }
    }

    fun showDetailsSheet() {
        _uiState.update { it.copy(isSheetVisible = true) }
        if (!_uiState.value.hasLoadedOnce) {
            refresh()
        }
    }

    fun dismissDetailsSheet() {
        _uiState.update { it.copy(isSheetVisible = false) }
    }

    fun onCommandCopied(command: String) {
        if (command.isBlank()) return
        copiedResetJob?.cancel()
        _uiState.update { it.copy(lastCopiedCommand = command) }
        copiedResetJob = viewModelScope.launch {
            delay(2000L)
            _uiState.update { state ->
                if (state.lastCopiedCommand == command) {
                    state.copy(lastCopiedCommand = null)
                } else {
                    state
                }
            }
        }
    }

    fun onCopyFailed() {
        _events.trySend(DevModeEvent.HapticWarning)
        _events.trySend(DevModeEvent.ShowMessage(R.string.msg_copy_failed))
    }

    private fun applySnapshot(snapshot: DeveloperSystemSnapshot) {
        _uiState.update { current ->
            if (
                current.hasLoadedOnce &&
                current.isDeveloperModeEnabled == snapshot.isDeveloperModeEnabled &&
                current.hasWriteSecureSettings == snapshot.hasWriteSecureSettings &&
                current.isDisallowedByPolicy == snapshot.isDisallowedByPolicy &&
                current.isAdbEnabled == snapshot.isAdbEnabled &&
                current.packageName == snapshot.packageName
            ) {
                current
            } else {
                current.copy(
                    isDeveloperModeEnabled = snapshot.isDeveloperModeEnabled,
                    hasWriteSecureSettings = snapshot.hasWriteSecureSettings,
                    isDisallowedByPolicy = snapshot.isDisallowedByPolicy,
                    isAdbEnabled = snapshot.isAdbEnabled,
                    packageName = snapshot.packageName,
                    hasLoadedOnce = true,
                )
            }
        }
    }

    override fun onCleared() {
        stopObserving()
        pendingRefresh = false
        refreshJob?.cancel()
        toggleJob?.cancel()
        openDevSettingsJob?.cancel()
        busyIndicatorJob?.cancel()
        copiedResetJob?.cancel()
        super.onCleared()
    }

    class Factory(
        private val gatewayProvider: () -> DeveloperOptionsGateway,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(DevModeViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return DevModeViewModel(gateway = gatewayProvider()) as T
        }
    }
}
