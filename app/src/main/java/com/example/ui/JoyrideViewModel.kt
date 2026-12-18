package com.example.ui

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.CopilotAction
import com.example.ai.CopilotMessage
import com.example.ai.GeminiCopilotRepository
import com.example.data.JoyrideFirestoreRepository
import com.example.data.JoyridePreferences
import com.example.data.JoyrideSettings
import com.example.data.SkydiveSession
import com.example.data.UserProfile
import com.example.service.JoyrideAccessibilityService
import com.example.service.JoyrideForegroundService
import com.example.session.AccessibilityScreenContext
import com.example.session.JoyrideSessionManager
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

sealed interface CopilotUiState {
    data object Idle : CopilotUiState
    data object Loading : CopilotUiState
    data class Error(val message: String) : CopilotUiState
}

sealed interface FirestoreListState<out T> {
    data object Loading : FirestoreListState<Nothing>
    data class Success<T>(val data: T) : FirestoreListState<T>
    data class Error(val message: String) : FirestoreListState<Nothing>
}

enum class JoyrideTab {
    Launchpad,
    Copilot,
    Controls
}

class JoyrideViewModel(
    application: Application,
    private val firestoreRepository: JoyrideFirestoreRepository,
    val currentUserId: String,
    val userDisplayName: String
) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val repository = GeminiCopilotRepository()
    private val preferences = JoyridePreferences(appContext)

    val isSessionActive: StateFlow<Boolean> = JoyrideSessionManager.isSessionActive
    val isScreenShareActive: StateFlow<Boolean> = JoyrideSessionManager.isScreenShareActive
    val isMicSharingActive: StateFlow<Boolean> = JoyrideSessionManager.isMicSharingActive
    val remainingSeconds: StateFlow<Int> = JoyrideSessionManager.remainingSeconds
    val latestScreenFrame: StateFlow<Bitmap?> = JoyrideSessionManager.latestScreenFrame
    val accessibilityContext: StateFlow<AccessibilityScreenContext?> =
        JoyrideSessionManager.accessibilityContext

    val settings: StateFlow<JoyrideSettings> = preferences.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = JoyrideSettings()
    )

    val userProfile: StateFlow<UserProfile?> = firestoreRepository.observeUserProfile(currentUserId)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing user profile", rootError)
            _statusBanner.value = rootError.message ?: "Unable to sync profile."
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = null
        )

    val sessionHistoryState: StateFlow<FirestoreListState<List<SkydiveSession>>> =
        firestoreRepository.observeSessions(currentUserId)
            .map<List<SkydiveSession>, FirestoreListState<List<SkydiveSession>>> {
                FirestoreListState.Success(it)
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing Skydive sessions", rootError)
                emit(FirestoreListState.Error(rootError.message ?: "Failed to load session history"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000L),
                initialValue = FirestoreListState.Loading
            )

    private val _selectedTab = MutableStateFlow(JoyrideTab.Launchpad)
    val selectedTab: StateFlow<JoyrideTab> = _selectedTab.asStateFlow()

    private val _accessibilityEnabled = MutableStateFlow(
        JoyrideSessionManager.isAccessibilityEnabledInSettings(appContext)
    )
    val accessibilityEnabled: StateFlow<Boolean> = _accessibilityEnabled.asStateFlow()

    private val _micPermissionGranted = MutableStateFlow(
        JoyrideSessionManager.hasRecordAudioPermission(appContext)
    )
    val micPermissionGranted: StateFlow<Boolean> = _micPermissionGranted.asStateFlow()

    private val _notificationPermissionGranted = MutableStateFlow(
        JoyrideSessionManager.hasNotificationPermission(appContext)
    )
    val notificationPermissionGranted: StateFlow<Boolean> =
        _notificationPermissionGranted.asStateFlow()

    private val _messages = MutableStateFlow<List<CopilotMessage>>(emptyList())
    val messages: StateFlow<List<CopilotMessage>> = _messages.asStateFlow()

    private val _copilotState = MutableStateFlow<CopilotUiState>(CopilotUiState.Idle)
    val copilotState: StateFlow<CopilotUiState> = _copilotState.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _voiceAmplitude = MutableStateFlow(0f)
    val voiceAmplitude: StateFlow<Float> = _voiceAmplitude.asStateFlow()

    private val _liveTranscript = MutableStateFlow("")
    val liveTranscript: StateFlow<String> = _liveTranscript.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private var inferenceJob: Job? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var continueListeningAfterSpeech = false

    private var activeFirestoreSessionId: String? = null
    private var activeSessionPromptCount: Long = 0L
    private var lastSessionPromptSummary: String? = null
    private var wasSessionActive = false

    init {
        initTextToSpeech()
        initializeCloudProfile()
        observeSessionLifecycleForCloudSync()
    }

    private fun initializeCloudProfile() {
        viewModelScope.launch {
            val localSettings = preferences.settingsFlow.first()
            firestoreRepository.ensureUserProfile(
                displayName = userDisplayName,
                initialSettings = localSettings
            ).onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Failed to initialize cloud profile."
            }
        }
    }

    private fun observeSessionLifecycleForCloudSync() {
        viewModelScope.launch {
            JoyrideSessionManager.isSessionActive.collect { active ->
                if (wasSessionActive && !active) {
                    continueListeningAfterSpeech = false
                    finalizeActiveCloudSession()
                }
                wasSessionActive = active
            }
        }
    }

    private fun initTextToSpeech() {
        try {
            textToSpeech = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    textToSpeech?.language = Locale.US
                    textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit

                        override fun onDone(utteranceId: String?) {
                            if (continueListeningAfterSpeech && settings.value.handsFreeVoiceLoop) {
                                mainHandler.post {
                                    if (continueListeningAfterSpeech && !_isListening.value) {
                                        startVoiceListening(fromVoiceLoop = true)
                                    }
                                }
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            continueListeningAfterSpeech = false
                        }
                    })
                    ttsReady = true
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "TextToSpeech unavailable", e)
        }
    }

    fun refreshPermissionsAndServices() {
        _accessibilityEnabled.value =
            JoyrideSessionManager.isAccessibilityEnabledInSettings(appContext)
        _micPermissionGranted.value =
            JoyrideSessionManager.hasRecordAudioPermission(appContext)
        _notificationPermissionGranted.value =
            JoyrideSessionManager.hasNotificationPermission(appContext)
    }

    fun selectTab(tab: JoyrideTab) {
        _selectedTab.value = tab
    }

    fun showStatusMessage(message: String) {
        _statusBanner.value = message
    }

    fun clearStatusMessage() {
        _statusBanner.value = null
    }

    fun startForegroundSession(
        projectionResultCode: Int,
        projectionData: Intent?
    ) {
        val hasProjection = projectionResultCode == Activity.RESULT_OK && projectionData != null
        val mode = if (hasProjection) {
            SkydiveSession.MODE_SCREEN_AND_VOICE
        } else {
            SkydiveSession.MODE_VOICE_ONLY
        }
        val title = if (hasProjection) "Screen + Voice Launch" else "Voice Launch"

        JoyrideForegroundService.startSession(
            context = appContext,
            projectionResultCode = projectionResultCode,
            projectionData = projectionData
        )
        _selectedTab.value = JoyrideTab.Copilot

        viewModelScope.launch {
            activeSessionPromptCount = 0L
            lastSessionPromptSummary = null
            firestoreRepository.createSession(
                userId = currentUserId,
                title = title,
                mode = mode
            ).onSuccess { sessionId ->
                activeFirestoreSessionId = sessionId
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Couldn't record session in cloud."
            }
        }

        if (settings.value.handsFreeVoiceLoop && JoyrideSessionManager.hasRecordAudioPermission(appContext)) {
            mainHandler.postDelayed({
                if (!_isListening.value) {
                    startVoiceListening(fromVoiceLoop = true)
                }
            }, 350L)
        }
    }

    fun stopForegroundSession() {
        continueListeningAfterSpeech = false
        stopVoiceListening()
        textToSpeech?.stop()
        finalizeActiveCloudSession()
        JoyrideForegroundService.stopSession(appContext)
    }

    private fun finalizeActiveCloudSession() {
        val sessionId = activeFirestoreSessionId ?: return
        activeFirestoreSessionId = null
        val elapsedSeconds = (
            JoyrideSessionManager.MAX_SESSION_SECONDS - JoyrideSessionManager.remainingSeconds.value
            ).coerceIn(0, JoyrideSessionManager.MAX_SESSION_SECONDS).toLong()
        val promptCount = activeSessionPromptCount
        val summary = lastSessionPromptSummary

        viewModelScope.launch {
            firestoreRepository.updateSessionProgress(
                userId = currentUserId,
                sessionId = sessionId,
                summary = summary,
                durationSeconds = elapsedSeconds,
                promptCount = promptCount,
                completed = true
            ).onFailure { err ->
                Log.w(TAG, "Failed to finalize cloud session $sessionId", err)
            }
        }
    }

    fun deleteCloudSession(sessionId: String) {
        viewModelScope.launch {
            firestoreRepository.deleteSession(currentUserId, sessionId)
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Failed to delete session."
                }
        }
    }

    fun setAutoSpeakReplies(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setAutoSpeakReplies(enabled)
            if (!enabled) {
                continueListeningAfterSpeech = false
                textToSpeech?.stop()
            }
            val current = settings.value
            firestoreRepository.updatePreferences(
                userId = currentUserId,
                autoSpeakReplies = enabled,
                includeScreenContext = current.includeScreenContext,
                includeAccessibilityTree = current.includeAccessibilityTree
            )
        }
    }

    fun setIncludeScreenContext(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setIncludeScreenContext(enabled)
            val current = settings.value
            firestoreRepository.updatePreferences(
                userId = currentUserId,
                autoSpeakReplies = current.autoSpeakReplies,
                includeScreenContext = enabled,
                includeAccessibilityTree = current.includeAccessibilityTree
            )
        }
    }

    fun setIncludeAccessibilityTree(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setIncludeAccessibilityTree(enabled)
            val current = settings.value
            firestoreRepository.updatePreferences(
                userId = currentUserId,
                autoSpeakReplies = current.autoSpeakReplies,
                includeScreenContext = current.includeScreenContext,
                includeAccessibilityTree = enabled
            )
        }
    }

    fun setHandsFreeVoiceLoop(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setHandsFreeVoiceLoop(enabled)
            if (!enabled) {
                continueListeningAfterSpeech = false
            }
        }
    }

    fun toggleVoiceListening() {
        if (_isListening.value) {
            continueListeningAfterSpeech = false
            stopVoiceListening()
        } else {
            startVoiceListening(fromVoiceLoop = settings.value.handsFreeVoiceLoop)
        }
    }

    private fun startVoiceListening(fromVoiceLoop: Boolean) {
        if (!JoyrideSessionManager.hasRecordAudioPermission(appContext)) {
            continueListeningAfterSpeech = false
            _statusBanner.value = "Grant Microphone access on Launchpad to speak with Jetpack."
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            continueListeningAfterSpeech = false
            _statusBanner.value =
                "On-device speech recognition isn't available here—type your prompt below."
            return
        }
        try {
            continueListeningAfterSpeech = fromVoiceLoop
            textToSpeech?.stop()
            speechRecognizer?.destroy()
            val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
            speechRecognizer = recognizer

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _isListening.value = true
                    _liveTranscript.value = ""
                }

                override fun onBeginningOfSpeech() = Unit

                override fun onRmsChanged(rmsdB: Float) {
                    _voiceAmplitude.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    _isListening.value = false
                    _voiceAmplitude.value = 0f
                }

                override fun onError(error: Int) {
                    _isListening.value = false
                    _voiceAmplitude.value = 0f
                    continueListeningAfterSpeech = false
                    if (error != SpeechRecognizer.ERROR_NO_MATCH &&
                        error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    ) {
                        _statusBanner.value =
                            "Voice input paused (code $error). Tap mic or type below."
                    }
                }

                override fun onResults(results: Bundle?) {
                    _isListening.value = false
                    _voiceAmplitude.value = 0f
                    val matches = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    _liveTranscript.value = ""
                    if (spoken.isNotEmpty()) {
                        sendPrompt(spoken, fromVoice = true)
                    } else {
                        continueListeningAfterSpeech = false
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (partial.isNotBlank()) {
                        _liveTranscript.value = partial
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            }
            recognizer.startListening(recognizerIntent)
        } catch (e: Exception) {
            Log.e(TAG, "SpeechRecognizer start failed", e)
            _isListening.value = false
            continueListeningAfterSpeech = false
            _statusBanner.value = "Unable to start voice recognizer. Use the text input below."
        }
    }

    fun stopVoiceListening() {
        continueListeningAfterSpeech = false
        try {
            speechRecognizer?.stopListening()
        } catch (_: Exception) {
        }
        _isListening.value = false
        _voiceAmplitude.value = 0f
    }

    fun askAboutCurrentScreen() {
        val hasScreen = latestScreenFrame.value != null
        val hasA11y = !accessibilityContext.value?.visibleTextSummary.isNullOrBlank()
        val prompt = when {
            hasScreen || hasA11y -> "What's on my screen right now, and what can I do next?"
            else -> "Give me a quick 3-step tip for using Jetpack voice control across apps."
        }
        sendPrompt(prompt, fromVoice = false)
    }

    fun sendPrompt(rawText: String, fromVoice: Boolean = false) {
        val prompt = rawText.trim()
        if (prompt.isEmpty()) return

        // Handle instant deterministic voice commands first for zero-latency control
        val localCommandResult = tryExecuteInstantVoiceCommand(prompt)
        if (localCommandResult != null) {
            val (replyText, actionBadge) = localCommandResult
            val userMsg = CopilotMessage(
                id = UUID.randomUUID().toString(),
                isUser = true,
                text = prompt
            )
            val joyMsg = CopilotMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = replyText,
                executedActionLabel = actionBadge
            )
            _messages.value = _messages.value + userMsg + joyMsg
            speakReply(replyText, keepLoop = fromVoice && settings.value.handsFreeVoiceLoop)
            return
        }

        val profilePrefs = userProfile.value
        val localPrefs = settings.value
        val autoSpeak = profilePrefs?.autoSpeakReplies ?: localPrefs.autoSpeakReplies
        val includeScreen = profilePrefs?.includeScreenContext ?: localPrefs.includeScreenContext
        val includeA11y = profilePrefs?.includeAccessibilityTree ?: localPrefs.includeAccessibilityTree

        val screenBitmap = if (includeScreen) latestScreenFrame.value else null
        val a11ySummary = if (includeA11y) {
            accessibilityContext.value?.let { ctx ->
                "App: ${ctx.packageName}\nVisible elements: ${ctx.visibleTextSummary}"
            }
        } else {
            null
        }

        val userMessage = CopilotMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            text = prompt,
            hasScreenSnapshot = screenBitmap != null
        )
        val historySnapshot = _messages.value
        _messages.value = historySnapshot + userMessage

        activeSessionPromptCount += 1L
        lastSessionPromptSummary = prompt.take(240)
        val activeId = activeFirestoreSessionId
        if (activeId != null) {
            val elapsed = (
                JoyrideSessionManager.MAX_SESSION_SECONDS - JoyrideSessionManager.remainingSeconds.value
                ).coerceIn(0, JoyrideSessionManager.MAX_SESSION_SECONDS).toLong()
            viewModelScope.launch {
                firestoreRepository.updateSessionProgress(
                    userId = currentUserId,
                    sessionId = activeId,
                    summary = lastSessionPromptSummary,
                    durationSeconds = elapsed,
                    promptCount = activeSessionPromptCount,
                    completed = false
                )
            }
        }

        inferenceJob?.cancel()
        inferenceJob = viewModelScope.launch {
            _copilotState.value = CopilotUiState.Loading
            try {
                val aiResponse = repository.askCopilotAction(
                    userPrompt = prompt,
                    screenBitmap = screenBitmap,
                    accessibilitySummary = a11ySummary,
                    recentHistory = historySnapshot
                )

                val actionBadge = executeCopilotAction(aiResponse.action, aiResponse.targetText)
                val finalReply = if (actionBadge == null &&
                    aiResponse.action != CopilotAction.NONE &&
                    aiResponse.action != CopilotAction.STOP_SESSION &&
                    !JoyrideAccessibilityService.isConnected()
                ) {
                    "${aiResponse.reply} (Enable Jetpack Controls in Accessibility so I can perform that tap or scroll.)"
                } else {
                    aiResponse.reply
                }

                _messages.value = _messages.value + CopilotMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = finalReply,
                    executedActionLabel = actionBadge
                )
                _copilotState.value = CopilotUiState.Idle

                val shouldKeepLoop = fromVoice &&
                    settings.value.handsFreeVoiceLoop &&
                    aiResponse.action != CopilotAction.STOP_SESSION
                if (autoSpeak) {
                    speakReply(finalReply, keepLoop = shouldKeepLoop)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini copilot inference failed", e)
                continueListeningAfterSpeech = false
                _copilotState.value = CopilotUiState.Error(
                    e.localizedMessage ?: "Couldn't reach Gemini right now. Please try again."
                )
            }
        }
    }

    private fun tryExecuteInstantVoiceCommand(raw: String): Pair<String, String?>? {
        val normalized = raw.trim().lowercase().replace(Regex("[.!?]+$"), "")
        return when {
            normalized in setOf("stop listening", "mute mic", "pause voice") -> {
                continueListeningAfterSpeech = false
                "Paused hands-free voice listening." to "VOICE PAUSED"
            }
            normalized in setOf("stop session", "stop jetpack", "stop skydive", "end session") -> {
                stopForegroundSession()
                "Stopped the Jetpack live session." to "SESSION STOPPED"
            }
            normalized in setOf("open launchpad", "go to launchpad") -> {
                selectTab(JoyrideTab.Launchpad)
                "Switched to Launchpad." to "TAB • LAUNCHPAD"
            }
            normalized in setOf("open controls", "open settings", "go to controls") -> {
                selectTab(JoyrideTab.Controls)
                "Opened Controls and session history." to "TAB • CONTROLS"
            }
            normalized in setOf("back", "go back", "navigate back") -> {
                val badge = executeCopilotAction(CopilotAction.BACK, null)
                val reply = if (badge != null) "Going back." else "Enable Jetpack Controls in Accessibility to go back across apps."
                reply to badge
            }
            normalized in setOf("home", "go home", "home screen") -> {
                val badge = executeCopilotAction(CopilotAction.HOME, null)
                val reply = if (badge != null) "Returning to home screen." else "Enable Jetpack Controls in Accessibility to jump home."
                reply to badge
            }
            normalized in setOf("recents", "recent apps", "open recents", "show recents") -> {
                val badge = executeCopilotAction(CopilotAction.RECENTS, null)
                val reply = if (badge != null) "Opening recent apps." else "Enable Jetpack Controls in Accessibility to open recents."
                reply to badge
            }
            normalized in setOf("notifications", "open notifications", "show notifications") -> {
                val badge = executeCopilotAction(CopilotAction.NOTIFICATIONS, null)
                val reply = if (badge != null) "Opening notifications." else "Enable Jetpack Controls in Accessibility to open notifications."
                reply to badge
            }
            normalized in setOf("quick settings", "open quick settings", "show quick settings") -> {
                val badge = executeCopilotAction(CopilotAction.QUICK_SETTINGS, null)
                val reply = if (badge != null) "Opening Quick Settings." else "Enable Jetpack Controls in Accessibility to open Quick Settings."
                reply to badge
            }
            normalized in setOf("scroll down", "swipe down", "page down") -> {
                val badge = executeCopilotAction(CopilotAction.SCROLL_DOWN, null)
                val reply = if (badge != null) "Scrolled down." else "Nothing scrollable or Jetpack Controls is off."
                reply to badge
            }
            normalized in setOf("scroll up", "swipe up", "page up") -> {
                val badge = executeCopilotAction(CopilotAction.SCROLL_UP, null)
                val reply = if (badge != null) "Scrolled up." else "Nothing scrollable or Jetpack Controls is off."
                reply to badge
            }
            normalized.startsWith("tap ") || normalized.startsWith("click ") || normalized.startsWith("press ") || normalized.startsWith("open ") -> {
                val target = raw.trim().substringAfter(' ').trim()
                val badge = executeCopilotAction(CopilotAction.TAP_TEXT, target)
                val reply = if (badge != null) {
                    "Tapped $target."
                } else {
                    "Couldn't find \"$target\" on screen, or Jetpack Controls is off."
                }
                reply to badge
            }
            else -> null
        }
    }

    private fun executeCopilotAction(action: CopilotAction, targetText: String?): String? {
        return when (action) {
            CopilotAction.NONE -> null
            CopilotAction.BACK -> if (JoyrideAccessibilityService.performBack()) "ACTION • BACK" else null
            CopilotAction.HOME -> if (JoyrideAccessibilityService.performHome()) "ACTION • HOME" else null
            CopilotAction.RECENTS -> if (JoyrideAccessibilityService.performRecents()) "ACTION • RECENTS" else null
            CopilotAction.NOTIFICATIONS -> if (JoyrideAccessibilityService.openNotifications()) "ACTION • NOTIFICATIONS" else null
            CopilotAction.QUICK_SETTINGS -> if (JoyrideAccessibilityService.openQuickSettings()) "ACTION • QUICK SETTINGS" else null
            CopilotAction.SCROLL_DOWN -> if (JoyrideAccessibilityService.scrollDown()) "ACTION • SCROLL DOWN" else null
            CopilotAction.SCROLL_UP -> if (JoyrideAccessibilityService.scrollUp()) "ACTION • SCROLL UP" else null
            CopilotAction.TAP_TEXT -> {
                val query = targetText.orEmpty().trim()
                if (query.isNotEmpty() && JoyrideAccessibilityService.tapElement(query)) {
                    "ACTION • TAPPED \"$query\""
                } else {
                    null
                }
            }
            CopilotAction.STOP_SESSION -> {
                stopForegroundSession()
                "SESSION STOPPED"
            }
        }
    }

    private fun speakReply(text: String, keepLoop: Boolean) {
        continueListeningAfterSpeech = keepLoop
        if (!ttsReady) return
        textToSpeech?.speak(
            text,
            TextToSpeech.QUEUE_FLUSH,
            null,
            "joy_reply_${System.currentTimeMillis()}"
        )
    }

    fun dismissError() {
        _copilotState.value = CopilotUiState.Idle
    }

    fun clearSessionTranscript() {
        _messages.value = emptyList()
        _copilotState.value = CopilotUiState.Idle
    }

    override fun onCleared() {
        continueListeningAfterSpeech = false
        speechRecognizer?.destroy()
        textToSpeech?.shutdown()
        super.onCleared()
    }

    companion object {
        private const val TAG = "JoyrideViewModel"
    }
}
