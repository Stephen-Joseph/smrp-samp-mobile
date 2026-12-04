package com.smrp.launcher.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.smrp.launcher.data.CachePhase
import com.smrp.launcher.launcher.GameCrashReporter
import com.smrp.launcher.ui.components.CacheProgressCard
import com.smrp.launcher.ui.components.LaunchAlertDialog
import com.smrp.launcher.ui.components.NicknameCard
import com.smrp.launcher.ui.components.ServerStatusCard
import com.smrp.launcher.ui.components.SettingsDialog
import com.smrp.launcher.ui.theme.AccentAmber
import com.smrp.launcher.ui.theme.AccentBlue
import com.smrp.launcher.ui.theme.AccentBlueDark
import com.smrp.launcher.ui.theme.AccentOrange
import com.smrp.launcher.ui.theme.CardBorder
import com.smrp.launcher.ui.theme.CardSurface
import com.smrp.launcher.ui.theme.CardSurfaceElevated
import com.smrp.launcher.ui.theme.DarkBackground
import com.smrp.launcher.ui.theme.DarkSurface
import com.smrp.launcher.ui.theme.TextMuted
import com.smrp.launcher.ui.theme.TextPrimary
import com.smrp.launcher.ui.theme.TextSecondary

@Composable
fun LauncherScreen(
    viewModel: MainViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val activity = context as? Activity

    val serverStatus by viewModel.serverStatus.collectAsStateWithLifecycle()
    val cacheState by viewModel.cacheState.collectAsStateWithLifecycle()
    val nickname by viewModel.nickname.collectAsStateWithLifecycle()
    val isNicknameValid by viewModel.isNicknameValid.collectAsStateWithLifecycle()
    val launchAlert by viewModel.launchAlert.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()

    var showSettingsDialog by remember { mutableStateOf(false) }
    var lastCrashReport by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val report = GameCrashReporter.readAndClearLastCrash(context)
                if (report != null) {
                    lastCrashReport = report
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Foreground download runs regardless; permission enables status bar progress notification
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun triggerDownloadWithNotificationPermission(forceRedownload: Boolean) {
        viewModel.startDownload(forceRedownload = forceRedownload)
    }

    // Keep screen awake while downloading or extracting
    val keepScreenOn = cacheState.phase == CachePhase.DOWNLOADING ||
        cacheState.phase == CachePhase.EXTRACTING

    DisposableEffect(view, activity, keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        if (keepScreenOn) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            view.keepScreenOn = false
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(toastMessage) {
        val message = toastMessage
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            viewModel.clearToastMessage()
        }
    }

    Scaffold(
        containerColor = DarkBackground,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = CardSurfaceElevated,
                    contentColor = TextPrimary
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            DarkBackground,
                            DarkSurface,
                            DarkBackground
                        )
                    )
                )
                .padding(innerPadding)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                TopLauncherHeader(onOpenSettings = { showSettingsDialog = true })

                Spacer(modifier = Modifier.height(16.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ServerStatusCard(
                        status = serverStatus,
                        onRefresh = { viewModel.refreshServerStatus() }
                    )

                    NicknameCard(
                        nickname = nickname,
                        isValid = isNicknameValid,
                        onNicknameChange = { viewModel.updateNickname(it) }
                    )

                    CacheProgressCard(
                        cacheState = cacheState,
                        onPauseDownload = { viewModel.pauseDownload() }
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                }

                Spacer(modifier = Modifier.height(12.dp))

                PrimaryActionButton(
                    isReady = cacheState.isReady,
                    isBusy = cacheState.isBusy,
                    canResume = cacheState.canResume,
                    phase = cacheState.phase,
                    isNicknameValid = isNicknameValid,
                    onDownloadClick = { triggerDownloadWithNotificationPermission(forceRedownload = false) },
                    onPlayClick = { viewModel.launchGame(context) }
                )
            }
        }
    }

    if (showSettingsDialog) {
        SettingsDialog(
            cacheDirectoryPath = cacheState.cacheDirectoryPath,
            isBusy = cacheState.isBusy,
            onVerifyFiles = { viewModel.verifyFiles(showFeedback = true) },
            onRedownloadFiles = { triggerDownloadWithNotificationPermission(forceRedownload = true) },
            onDismiss = { showSettingsDialog = false }
        )
    }

    launchAlert?.let { alert ->
        LaunchAlertDialog(
            alert = alert,
            onDismiss = { viewModel.dismissLaunchAlert() }
        )
    }

    lastCrashReport?.let { report ->
        AlertDialog(
            onDismissRequest = { lastCrashReport = null },
            containerColor = CardSurface,
            title = {
                Text(
                    text = "Game Crash Details",
                    color = TextPrimary,
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = report,
                        color = TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { lastCrashReport = null }) {
                    Text("Close", color = AccentOrange)
                }
            }
        )
    }
}

@Composable
private fun TopLauncherHeader(
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(listOf(AccentOrange, AccentAmber))
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.SportsEsports,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
            Column {
                Text(
                    text = "SMRP MOBILE",
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary
                )
                Text(
                    text = "SA-MP Test Launcher",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }

        IconButton(
            onClick = onOpenSettings,
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
        ) {
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = "Settings",
                tint = TextPrimary
            )
        }
    }
}

@Composable
private fun PrimaryActionButton(
    isReady: Boolean,
    isBusy: Boolean,
    canResume: Boolean,
    phase: CachePhase,
    isNicknameValid: Boolean,
    onDownloadClick: () -> Unit,
    onPlayClick: () -> Unit
) {
    val enabled = when {
        isBusy -> false
        isReady -> isNicknameValid
        else -> true
    }

    val buttonText = when {
        phase == CachePhase.CHECKING -> "CHECKING FILES..."
        phase == CachePhase.DOWNLOADING -> "DOWNLOADING..."
        phase == CachePhase.EXTRACTING -> "EXTRACTING..."
        isReady -> "PLAY"
        canResume -> "RESUME DOWNLOAD"
        phase == CachePhase.ERROR -> "RETRY DOWNLOAD"
        else -> "DOWNLOAD GAME FILES"
    }

    val gradientColors = when {
        !enabled -> listOf(CardSurfaceElevated, CardSurfaceElevated)
        isReady -> listOf(AccentOrange, AccentAmber)
        else -> listOf(AccentBlueDark, AccentBlue)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        if (isReady && !isNicknameValid) {
            Text(
                text = "Enter a valid Firstname_Lastname nickname to enable Play",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = 8.dp)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.horizontalGradient(gradientColors))
                .then(
                    if (!enabled) {
                        Modifier.border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                    } else {
                        Modifier
                    }
                )
                .alpha(if (enabled || isBusy) 1f else 0.72f)
                .clickable(enabled = enabled, role = Role.Button) {
                    if (isReady) onPlayClick() else onDownloadClick()
                },
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(PaddingValues(horizontal = 20.dp))
            ) {
                when {
                    isBusy -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.4.dp,
                            color = TextPrimary
                        )
                    }
                    isReady -> {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = if (enabled) Color.White else TextMuted,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    else -> {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = buttonText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (enabled || isBusy) Color.White else TextMuted
                )
            }
        }
    }
}
