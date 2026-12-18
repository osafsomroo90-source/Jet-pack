package com.example.session

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.TileService
import android.text.TextUtils
import androidx.core.content.ContextCompat
import com.example.service.JoyrideAccessibilityService
import com.example.service.JoyrideTileService
import com.example.widget.JoyrideWidgetProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AccessibilityScreenContext(
    val packageName: String,
    val visibleTextSummary: String,
    val updatedAtMs: Long
)

object JoyrideSessionManager {

    const val MAX_SESSION_SECONDS = 10 * 60 // 10-minute safeguard

    private val _isSessionActive = MutableStateFlow(false)
    val isSessionActive: StateFlow<Boolean> = _isSessionActive.asStateFlow()

    private val _isScreenShareActive = MutableStateFlow(false)
    val isScreenShareActive: StateFlow<Boolean> = _isScreenShareActive.asStateFlow()

    private val _isMicSharingActive = MutableStateFlow(false)
    val isMicSharingActive: StateFlow<Boolean> = _isMicSharingActive.asStateFlow()

    private val _remainingSeconds = MutableStateFlow(MAX_SESSION_SECONDS)
    val remainingSeconds: StateFlow<Int> = _remainingSeconds.asStateFlow()

    private val _latestScreenFrame = MutableStateFlow<Bitmap?>(null)
    val latestScreenFrame: StateFlow<Bitmap?> = _latestScreenFrame.asStateFlow()

    private val _accessibilityContext = MutableStateFlow<AccessibilityScreenContext?>(null)
    val accessibilityContext: StateFlow<AccessibilityScreenContext?> =
        _accessibilityContext.asStateFlow()

    private val _isAccessibilityServiceConnected = MutableStateFlow(false)
    val isAccessibilityServiceConnected: StateFlow<Boolean> =
        _isAccessibilityServiceConnected.asStateFlow()

    fun setSessionState(
        context: Context,
        active: Boolean,
        screenShareActive: Boolean = false,
        micActive: Boolean = false,
        remainingSec: Int = MAX_SESSION_SECONDS
    ) {
        _isSessionActive.value = active
        _isScreenShareActive.value = if (active) screenShareActive else false
        _isMicSharingActive.value = if (active) micActive else false
        _remainingSeconds.value = if (active) remainingSec else MAX_SESSION_SECONDS
        if (!active) {
            _latestScreenFrame.value = null
            _accessibilityContext.value = null
        }
        syncSystemSurfaces(context)
    }

    fun updateRemainingSeconds(context: Context, seconds: Int) {
        _remainingSeconds.value = seconds.coerceAtLeast(0)
        if (seconds % 15 == 0 || seconds <= 10) {
            syncSystemSurfaces(context)
        }
    }

    fun updateScreenFrame(bitmap: Bitmap?) {
        _latestScreenFrame.value = bitmap
    }

    fun updateAccessibilityConnected(connected: Boolean) {
        _isAccessibilityServiceConnected.value = connected
    }

    fun updateAccessibilityContext(packageName: String, summary: String) {
        if (_isSessionActive.value) {
            _accessibilityContext.value = AccessibilityScreenContext(
                packageName = packageName,
                visibleTextSummary = summary,
                updatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun syncSystemSurfaces(context: Context) {
        val appContext = context.applicationContext
        JoyrideWidgetProvider.updateAllWidgets(appContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                TileService.requestListeningState(
                    appContext,
                    ComponentName(appContext, JoyrideTileService::class.java)
                )
            } catch (_: Exception) {
                // Ignore if tile has not been added to Quick Settings yet
            }
        }
    }

    fun isAccessibilityEnabledInSettings(context: Context): Boolean {
        if (_isAccessibilityServiceConnected.value) return true
        val expectedComponent = ComponentName(context, JoyrideAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val componentString = splitter.next()
            val parsed = ComponentName.unflattenFromString(componentString)
            if (parsed == expectedComponent) {
                return true
            }
        }
        return false
    }

    fun hasRecordAudioPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    fun hasNotificationPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun formatCountdown(seconds: Int): String {
        val clamped = seconds.coerceAtLeast(0)
        val mins = clamped / 60
        val secs = clamped % 60
        return "%02d:%02d".format(mins, secs)
    }
}
