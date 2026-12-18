package com.example

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FlightTakeoff
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ai.configureAppCheck
import com.example.auth.authStateFlow
import com.example.auth.signOut
import com.example.data.JoyrideFirestoreRepository
import com.example.service.JoyrideTileService
import com.example.session.JoyrideSessionManager
import com.example.ui.JoyrideTab
import com.example.ui.JoyrideViewModel
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ControlsScreen
import com.example.ui.screens.LaunchpadScreen
import com.example.ui.screens.LiveCopilotScreen
import com.example.ui.theme.JoyrideTheme
import com.example.widget.JoyrideWidgetProvider
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.flowOf

class MainActivity : ComponentActivity() {

    private var openCopilotSignal by mutableStateOf(false)
    private var requestStartSignal by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        handleShortcutIntent(intent)

        setContent {
            JoyrideTheme {
                AppNavigation(
                    openCopilotSignal = openCopilotSignal,
                    requestStartSignal = requestStartSignal,
                    onConsumeCopilotSignal = { openCopilotSignal = false },
                    onConsumeRequestStartSignal = { requestStartSignal = false },
                    onRequestPinQuickSettings = { onMessage ->
                        requestAddQuickSettingsTile(onMessage)
                    },
                    onRequestPinWidget = { onMessage ->
                        requestPinHomeWidget(onMessage)
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntent(intent)
    }

    private fun handleShortcutIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_OPEN_COPILOT, false)) {
            openCopilotSignal = true
        }
        if (intent.getBooleanExtra(EXTRA_REQUEST_START, false)) {
            requestStartSignal = true
        }
    }

    private fun requestAddQuickSettingsTile(onMessage: (String) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val statusBarManager = getSystemService(StatusBarManager::class.java)
            statusBarManager.requestAddTileService(
                ComponentName(this, JoyrideTileService::class.java),
                getString(R.string.qs_tile_label),
                Icon.createWithResource(this, R.drawable.ic_qs_joyride),
                mainExecutor
            ) { result ->
                val message = when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                        "Jetpack tile added to Quick Settings!"
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                        "Jetpack tile is already in Quick Settings."
                    else ->
                        "Swipe down twice to add Jetpack from Quick Settings edit mode."
                }
                onMessage(message)
            }
        } else {
            onMessage("Swipe down Quick Settings, tap Edit, and drag the Jetpack tile up.")
        }
    }

    private fun requestPinHomeWidget(onMessage: (String) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val appWidgetManager = AppWidgetManager.getInstance(this)
            val provider = ComponentName(this, JoyrideWidgetProvider::class.java)
            if (appWidgetManager.isRequestPinAppWidgetSupported) {
                appWidgetManager.requestPinAppWidget(provider, null, null)
            } else {
                onMessage("Long-press your home screen, open Widgets, and pick Jetpack.")
            }
        } else {
            onMessage("Long-press your home screen, open Widgets, and pick Jetpack.")
        }
    }

    companion object {
        const val EXTRA_REQUEST_START = "extra_request_start"
        const val EXTRA_OPEN_COPILOT = "extra_open_copilot"
    }
}

@Composable
private fun AppNavigation(
    openCopilotSignal: Boolean,
    requestStartSignal: Boolean,
    onConsumeCopilotSignal: () -> Unit,
    onConsumeRequestStartSignal: () -> Unit,
    onRequestPinQuickSettings: ((String) -> Unit) -> Unit,
    onRequestPinWidget: ((String) -> Unit) -> Unit
) {
    val context = LocalContext.current
    val isFirebaseConfigured = remember(context) {
        FirebaseApp.getApps(context).isNotEmpty()
    }
    var useLocalMode by rememberSaveable { mutableStateOf(false) }

    val auth = remember(isFirebaseConfigured) {
        if (isFirebaseConfigured) Firebase.auth else null
    }
    val currentUser by (auth?.authStateFlow() ?: flowOf(null)).collectAsStateWithLifecycle(
        initialValue = auth?.currentUser
    )
    val user = currentUser

    if (user == null && !useLocalMode) {
        AuthScreen(
            onAuthSuccess = {},
            isFirebaseConfigured = isFirebaseConfigured,
            onContinueLocalMode = { useLocalMode = true }
        )
    } else {
        val isGuest = user == null
        val uid = user?.uid.orEmpty()
        val displayName = if (isGuest) "Guest Account" else user?.displayName.orEmpty().ifBlank { "Pilot" }
        val shellKey = if (uid.isNotBlank()) uid else "guest_mode"
        key(shellKey) {
            val joyrideViewModel: JoyrideViewModel = viewModel(
                key = shellKey,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) as Application
                        val firestoreRepo = if (isFirebaseConfigured && uid.isNotBlank()) {
                            val databaseId = app.getString(R.string.firestore_database_id)
                            val db = FirebaseFirestore.getInstance(databaseId)
                            JoyrideFirestoreRepository(db)
                        } else {
                            JoyrideFirestoreRepository(db = null, auth = null)
                        }
                        JoyrideViewModel(
                            application = app,
                            firestoreRepository = firestoreRepo,
                            currentUserId = uid,
                            userDisplayName = displayName
                        )
                    }
                }
            )
            JoyrideAuthenticatedShell(
                viewModel = joyrideViewModel,
                isGuestMode = isGuest,
                openCopilotSignal = openCopilotSignal,
                requestStartSignal = requestStartSignal,
                onConsumeCopilotSignal = onConsumeCopilotSignal,
                onConsumeRequestStartSignal = onConsumeRequestStartSignal,
                onRequestPinQuickSettings = {
                    onRequestPinQuickSettings { msg -> joyrideViewModel.showStatusMessage(msg) }
                },
                onRequestPinWidget = {
                    onRequestPinWidget { msg -> joyrideViewModel.showStatusMessage(msg) }
                },
                onLocalSignOut = { useLocalMode = false }
            )
        }
    }
}

@Composable
private fun JoyrideAuthenticatedShell(
    viewModel: JoyrideViewModel,
    isGuestMode: Boolean,
    openCopilotSignal: Boolean,
    requestStartSignal: Boolean,
    onConsumeCopilotSignal: () -> Unit,
    onConsumeRequestStartSignal: () -> Unit,
    onRequestPinQuickSettings: () -> Unit,
    onRequestPinWidget: () -> Unit,
    onLocalSignOut: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val isSessionActive by viewModel.isSessionActive.collectAsStateWithLifecycle()
    val isScreenShareActive by viewModel.isScreenShareActive.collectAsStateWithLifecycle()
    val isMicSharingActive by viewModel.isMicSharingActive.collectAsStateWithLifecycle()
    val remainingSeconds by viewModel.remainingSeconds.collectAsStateWithLifecycle()
    val accessibilityEnabled by viewModel.accessibilityEnabled.collectAsStateWithLifecycle()
    val micGranted by viewModel.micPermissionGranted.collectAsStateWithLifecycle()
    val notificationsGranted by viewModel.notificationPermissionGranted.collectAsStateWithLifecycle()
    val latestScreenFrame by viewModel.latestScreenFrame.collectAsStateWithLifecycle()
    val accessibilityContext by viewModel.accessibilityContext.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val copilotState by viewModel.copilotState.collectAsStateWithLifecycle()
    val isListening by viewModel.isListening.collectAsStateWithLifecycle()
    val voiceAmplitude by viewModel.voiceAmplitude.collectAsStateWithLifecycle()
    val liveTranscript by viewModel.liveTranscript.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val userProfile by viewModel.userProfile.collectAsStateWithLifecycle()
    val sessionHistoryState by viewModel.sessionHistoryState.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissionsAndServices()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(openCopilotSignal) {
        if (openCopilotSignal) {
            viewModel.selectTab(JoyrideTab.Copilot)
            onConsumeCopilotSignal()
        }
    }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    val screenCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            viewModel.startForegroundSession(
                projectionResultCode = result.resultCode,
                projectionData = result.data
            )
        } else if (JoyrideSessionManager.hasRecordAudioPermission(context)) {
            viewModel.startForegroundSession(
                projectionResultCode = Activity.RESULT_CANCELED,
                projectionData = null
            )
            viewModel.showStatusMessage(
                "Started voice-only session. Tap Screen anytime to add screen share."
            )
        } else {
            viewModel.showStatusMessage("Screen share was cancelled.")
        }
    }

    val launchScreenShareFlow: () -> Unit = {
        val manager =
            context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
    }

    val micPermissionForStartLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissionsAndServices()
        if (!granted) {
            viewModel.showStatusMessage(
                "Microphone declined — starting screen share without voice mic."
            )
        }
        launchScreenShareFlow()
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissionsAndServices()
        viewModel.showStatusMessage(
            if (granted) "Microphone permission enabled!" else "Microphone permission denied."
        )
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissionsAndServices()
        viewModel.showStatusMessage(
            if (granted) "Session notifications enabled!" else "Notification permission denied."
        )
    }

    val startSkydiveFlow: () -> Unit = {
        if (!JoyrideSessionManager.hasRecordAudioPermission(context)) {
            micPermissionForStartLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            launchScreenShareFlow()
        }
    }

    LaunchedEffect(requestStartSignal) {
        if (requestStartSignal) {
            onConsumeRequestStartSignal()
            if (!isSessionActive) {
                startSkydiveFlow()
            }
        }
    }

    val openAccessibilitySettings: () -> Unit = {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
    }

    BackHandler(enabled = selectedTab != JoyrideTab.Launchpad) {
        viewModel.selectTab(JoyrideTab.Launchpad)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 700.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavigationRail) {
                    JoyrideBottomBar(
                        selectedTab = selectedTab,
                        onSelectTab = viewModel::selectTab
                    )
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    JoyrideRail(
                        selectedTab = selectedTab,
                        onSelectTab = viewModel::selectTab
                    )
                }

                when (selectedTab) {
                    JoyrideTab.Launchpad -> LaunchpadScreen(
                        isSessionActive = isSessionActive,
                        isScreenShareActive = isScreenShareActive,
                        isMicSharingActive = isMicSharingActive,
                        remainingSeconds = remainingSeconds,
                        accessibilityEnabled = accessibilityEnabled,
                        micGranted = micGranted,
                        notificationsGranted = notificationsGranted,
                        onStartSession = startSkydiveFlow,
                        onStopSession = viewModel::stopForegroundSession,
                        onOpenAccessibilitySettings = openAccessibilitySettings,
                        onRequestMicPermission = {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onRequestNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationPermissionLauncher.launch(
                                    Manifest.permission.POST_NOTIFICATIONS
                                )
                            }
                        },
                        onAddQuickSettingsTile = onRequestPinQuickSettings,
                        onAddHomeWidget = onRequestPinWidget,
                        onOpenCopilotTab = { viewModel.selectTab(JoyrideTab.Copilot) }
                    )

                    JoyrideTab.Copilot -> LiveCopilotScreen(
                        isSessionActive = isSessionActive,
                        isScreenShareActive = isScreenShareActive,
                        remainingSeconds = remainingSeconds,
                        latestScreenFrame = latestScreenFrame,
                        accessibilityContext = accessibilityContext,
                        messages = messages,
                        copilotState = copilotState,
                        isListening = isListening,
                        voiceAmplitude = voiceAmplitude,
                        liveTranscript = liveTranscript,
                        autoSpeakReplies = userProfile?.autoSpeakReplies ?: settings.autoSpeakReplies,
                        handsFreeVoiceLoop = settings.handsFreeVoiceLoop,
                        onStartScreenShareSession = startSkydiveFlow,
                        onStopSession = viewModel::stopForegroundSession,
                        onToggleVoice = viewModel::toggleVoiceListening,
                        onToggleHandsFreeLoop = viewModel::setHandsFreeVoiceLoop,
                        onSendPrompt = { viewModel.sendPrompt(it, fromVoice = false) },
                        onAskAboutScreen = viewModel::askAboutCurrentScreen,
                        onToggleAutoSpeak = viewModel::setAutoSpeakReplies,
                        onClearMessages = viewModel::clearSessionTranscript,
                        onDismissError = viewModel::dismissError
                    )

                    JoyrideTab.Controls -> ControlsScreen(
                        userDisplayName = viewModel.userDisplayName,
                        isGuestMode = isGuestMode,
                        userProfile = userProfile,
                        sessionHistoryState = sessionHistoryState,
                        settings = settings,
                        accessibilityEnabled = accessibilityEnabled,
                        onToggleAutoSpeak = viewModel::setAutoSpeakReplies,
                        onToggleHandsFreeVoiceLoop = viewModel::setHandsFreeVoiceLoop,
                        onToggleScreenContext = viewModel::setIncludeScreenContext,
                        onToggleAccessibilityTree = viewModel::setIncludeAccessibilityTree,
                        onOpenAccessibilitySettings = openAccessibilitySettings,
                        onAddQuickSettingsTile = onRequestPinQuickSettings,
                        onAddHomeWidget = onRequestPinWidget,
                        onDeleteSession = viewModel::deleteCloudSession,
                        onSignOutClick = {
                            viewModel.stopForegroundSession()
                            onLocalSignOut()
                            signOut(credentialManager = credentialManager, scope = scope)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun JoyrideBottomBar(
    selectedTab: JoyrideTab,
    onSelectTab: (JoyrideTab) -> Unit
) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        NavigationBarItem(
            selected = selectedTab == JoyrideTab.Launchpad,
            onClick = { onSelectTab(JoyrideTab.Launchpad) },
            icon = {
                Icon(
                    imageVector = if (selectedTab == JoyrideTab.Launchpad) {
                        Icons.Rounded.FlightTakeoff
                    } else {
                        Icons.Outlined.FlightTakeoff
                    },
                    contentDescription = stringResource(R.string.nav_launchpad)
                )
            },
            label = { Text(stringResource(R.string.nav_launchpad)) },
            modifier = Modifier.testTag("nav_launchpad")
        )
        NavigationBarItem(
            selected = selectedTab == JoyrideTab.Copilot,
            onClick = { onSelectTab(JoyrideTab.Copilot) },
            icon = {
                Icon(
                    imageVector = if (selectedTab == JoyrideTab.Copilot) {
                        Icons.Rounded.AutoAwesome
                    } else {
                        Icons.Outlined.AutoAwesome
                    },
                    contentDescription = stringResource(R.string.nav_copilot)
                )
            },
            label = { Text(stringResource(R.string.nav_copilot)) },
            modifier = Modifier.testTag("nav_copilot")
        )
        NavigationBarItem(
            selected = selectedTab == JoyrideTab.Controls,
            onClick = { onSelectTab(JoyrideTab.Controls) },
            icon = {
                Icon(
                    imageVector = if (selectedTab == JoyrideTab.Controls) {
                        Icons.Rounded.Tune
                    } else {
                        Icons.Outlined.Tune
                    },
                    contentDescription = stringResource(R.string.nav_controls)
                )
            },
            label = { Text(stringResource(R.string.nav_controls)) },
            modifier = Modifier.testTag("nav_controls")
        )
    }
}

@Composable
private fun JoyrideRail(
    selectedTab: JoyrideTab,
    onSelectTab: (JoyrideTab) -> Unit
) {
    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
        NavigationRailItem(
            selected = selectedTab == JoyrideTab.Launchpad,
            onClick = { onSelectTab(JoyrideTab.Launchpad) },
            icon = {
                Icon(
                    imageVector = if (selectedTab == JoyrideTab.Launchpad) {
                        Icons.Rounded.FlightTakeoff
                    } else {
                        Icons.Outlined.FlightTakeoff
                    },
                    contentDescription = stringResource(R.string.nav_launchpad)
                )
            },
            label = { Text(stringResource(R.string.nav_launchpad)) },
            modifier = Modifier.testTag("rail_launchpad")
        )
        NavigationRailItem(
            selected = selectedTab == JoyrideTab.Copilot,
            onClick = { onSelectTab(JoyrideTab.Copilot) },
            icon = {
                Icon(
                    imageVector = if (selectedTab == JoyrideTab.Copilot) {
                        Icons.Rounded.AutoAwesome
                    } else {
                        Icons.Outlined.AutoAwesome
                    },
                    contentDescription = stringResource(R.string.nav_copilot)
                )
            },
            label = { Text(stringResource(R.string.nav_copilot)) },
            modifier = Modifier.testTag("rail_copilot")
        )
        NavigationRailItem(
            selected = selectedTab == JoyrideTab.Controls,
            onClick = { onSelectTab(JoyrideTab.Controls) },
            icon = {
                Icon(
                    imageVector = if (selectedTab == JoyrideTab.Controls) {
                        Icons.Rounded.Tune
                    } else {
                        Icons.Outlined.Tune
                    },
                    contentDescription = stringResource(R.string.nav_controls)
                )
            },
            label = { Text(stringResource(R.string.nav_controls)) },
            modifier = Modifier.testTag("rail_controls")
        )
    }
}
