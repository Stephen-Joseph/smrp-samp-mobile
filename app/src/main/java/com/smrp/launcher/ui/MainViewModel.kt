package com.smrp.launcher.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.smrp.launcher.data.CacheCheckStatus
import com.smrp.launcher.data.CacheDownloadManager
import com.smrp.launcher.data.CachePhase
import com.smrp.launcher.data.CacheState
import com.smrp.launcher.data.PreferencesRepository
import com.smrp.launcher.data.SampQueryClient
import com.smrp.launcher.data.ServerStatus
import com.smrp.launcher.data.SettingsIniWriter
import com.smrp.launcher.launcher.GameLauncher
import com.smrp.launcher.launcher.LaunchResult
import com.smrp.launcher.service.CacheDownloadService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class LaunchAlert {
    data class ExternalClientNotInstalled(val packageName: String) : LaunchAlert()
    data class Error(val message: String) : LaunchAlert()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val preferences = PreferencesRepository(application)
    private val sampQueryClient = SampQueryClient()
    private val cacheDownloadManager = CacheDownloadManager.getInstance(application)

    private val _serverStatus = MutableStateFlow(ServerStatus(isChecking = true))
    val serverStatus: StateFlow<ServerStatus> = _serverStatus.asStateFlow()

    val cacheState: StateFlow<CacheState> = cacheDownloadManager.state

    private val initialNickname = preferences.getNickname()
    private val _nickname = MutableStateFlow(initialNickname)
    val nickname: StateFlow<String> = _nickname.asStateFlow()

    private val _isNicknameValid = MutableStateFlow(preferences.isValidNickname(initialNickname))
    val isNicknameValid: StateFlow<Boolean> = _isNicknameValid.asStateFlow()

    private val _launchAlert = MutableStateFlow<LaunchAlert?>(null)
    val launchAlert: StateFlow<LaunchAlert?> = _launchAlert.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private var queryJob: Job? = null
    private var verifyOrLaunchJob: Job? = null

    init {
        refreshServerStatus()
        verifyFiles(showFeedback = false)
    }

    fun refreshServerStatus() {
        if (queryJob?.isActive == true) return
        queryJob = viewModelScope.launch {
            _serverStatus.value = _serverStatus.value.copy(isChecking = true, errorMessage = null)
            _serverStatus.value = sampQueryClient.queryServerInfo()
        }
    }

    fun updateNickname(input: String) {
        val sanitized = input.replace("\n", "").replace("\r", "")
        _nickname.value = sanitized
        val isValid = preferences.isValidNickname(sanitized)
        _isNicknameValid.value = isValid
        preferences.saveNickname(sanitized)
        if (isValid) {
            runCatching { SettingsIniWriter.writeSettings(getApplication(), sanitized) }
        }
    }

    fun verifyFiles(showFeedback: Boolean = true) {
        if (cacheState.value.phase == CachePhase.DOWNLOADING ||
            cacheState.value.phase == CachePhase.EXTRACTING ||
            verifyOrLaunchJob?.isActive == true
        ) {
            return
        }
        verifyOrLaunchJob = viewModelScope.launch {
            when (val status = cacheDownloadManager.checkForUpdates()) {
                CacheCheckStatus.UpToDate -> {
                    if (showFeedback) {
                        _toastMessage.value = "Verification passed: Game files are up to date."
                    }
                }
                is CacheCheckStatus.OfflineUsingLocal -> {
                    if (showFeedback) {
                        _toastMessage.value = "Offline mode: Local game files verified."
                    }
                }
                is CacheCheckStatus.NeedsDownload -> {
                    if (status.autoStart) {
                        CacheDownloadService.startDownload(
                            getApplication(),
                            forceRedownload = status.forceCleanStart
                        )
                        if (showFeedback) {
                            _toastMessage.value = "Update detected — downloading game files..."
                        }
                    } else if (showFeedback && cacheState.value.phase == CachePhase.PAUSED) {
                        val sizeInfo = cacheState.value.formattedSizeProgress.ifEmpty { "Partial archive" }
                        _toastMessage.value = "Saved progress ($sizeInfo). Tap Resume Download."
                    }
                }
                is CacheCheckStatus.Failed -> {
                    if (showFeedback) {
                        _toastMessage.value = status.errorMessage
                    }
                }
            }
        }
    }

    fun startDownload(forceRedownload: Boolean = false) {
        if (cacheState.value.phase == CachePhase.DOWNLOADING || cacheState.value.phase == CachePhase.EXTRACTING) {
            return
        }
        CacheDownloadService.startDownload(getApplication(), forceRedownload = forceRedownload)
    }

    fun pauseDownload() {
        CacheDownloadService.pauseDownload(getApplication())
    }

    fun launchGame(activityContext: Context) {
        val currentNick = _nickname.value.trim()
        if (!preferences.isValidNickname(currentNick)) {
            _toastMessage.value = "Enter a valid nickname (3-24 chars: A-Z, 0-9, _, [, ], ( ))."
            return
        }
        if (cacheState.value.isBusy || verifyOrLaunchJob?.isActive == true) {
            return
        }

        preferences.saveNickname(currentNick)

        verifyOrLaunchJob = viewModelScope.launch {
            when (val status = cacheDownloadManager.checkForUpdates()) {
                CacheCheckStatus.UpToDate,
                is CacheCheckStatus.OfflineUsingLocal -> {
                    executeGameLaunch(activityContext, currentNick)
                }
                is CacheCheckStatus.NeedsDownload -> {
                    CacheDownloadService.startDownload(
                        getApplication(),
                        forceRedownload = status.forceCleanStart
                    )
                    _toastMessage.value = "Downloading updated game files..."
                }
                is CacheCheckStatus.Failed -> {
                    _toastMessage.value = status.errorMessage
                }
            }
        }
    }

    private fun executeGameLaunch(activityContext: Context, nickname: String) {
        when (val result = GameLauncher.launch(activityContext, nickname)) {
            LaunchResult.LaunchedExternal -> {
                _toastMessage.value = "Saved SAMP/settings.ini and launched client."
            }
            LaunchResult.LaunchedEmbedded -> {
                _toastMessage.value = "Saved SAMP/settings.ini and launching SA-MP..."
            }
            is LaunchResult.ExternalClientNotInstalled -> {
                _launchAlert.value = LaunchAlert.ExternalClientNotInstalled(result.packageName)
            }
            is LaunchResult.LaunchError -> {
                _launchAlert.value = LaunchAlert.Error(result.message)
            }
        }
    }

    fun dismissLaunchAlert() {
        _launchAlert.value = null
    }

    fun clearToastMessage() {
        _toastMessage.value = null
    }
}
