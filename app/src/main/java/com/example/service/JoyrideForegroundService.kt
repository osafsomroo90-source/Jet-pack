package com.example.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.session.JoyrideSessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class JoyrideForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var timerJob: Job? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val captureHandler by lazy { Handler(Looper.getMainLooper()) }
    private var lastFrameCaptureMs: Long = 0L

    private var isMicActive: Boolean = false
    private var isScreenActive: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSession()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val projectionData: Intent? =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
                    }
                val hasMicPermission = JoyrideSessionManager.hasRecordAudioPermission(this)
                val hasProjection = resultCode == Activity.RESULT_OK && projectionData != null

                isMicActive = hasMicPermission
                isScreenActive = hasProjection

                val foregroundType = resolveForegroundServiceType(
                    hasProjection = hasProjection,
                    hasMic = hasMicPermission
                )

                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(
                            NOTIFICATION_ID,
                            buildNotification(JoyrideSessionManager.MAX_SESSION_SECONDS),
                            foregroundType
                        )
                    } else {
                        startForeground(
                            NOTIFICATION_ID,
                            buildNotification(JoyrideSessionManager.MAX_SESSION_SECONDS)
                        )
                    }
                } catch (e: SecurityException) {
                    Log.e(TAG, "Failed to promote foreground service", e)
                    stopSelf()
                    return START_NOT_STICKY
                }

                if (hasProjection && projectionData != null) {
                    setupMediaProjection(resultCode, projectionData)
                }

                JoyrideSessionManager.setSessionState(
                    context = this,
                    active = true,
                    screenShareActive = isScreenActive,
                    micActive = isMicActive,
                    remainingSec = JoyrideSessionManager.MAX_SESSION_SECONDS
                )
                startCountdownTimer()
            }
        }
        return START_NOT_STICKY
    }

    private fun resolveForegroundServiceType(hasProjection: Boolean, hasMic: Boolean): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        var type = 0
        if (hasProjection) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }
        if (hasMic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        return type
    }

    private fun setupMediaProjection(resultCode: Int, data: Intent) {
        tearDownProjection()
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(resultCode, data) ?: return
            mediaProjection = projection

            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    Log.d(TAG, "MediaProjection stopped by system")
                    isScreenActive = false
                    tearDownProjection()
                    if (!isMicActive) {
                        stopSession()
                    } else {
                        JoyrideSessionManager.setSessionState(
                            context = this@JoyrideForegroundService,
                            active = true,
                            screenShareActive = false,
                            micActive = true,
                            remainingSec = JoyrideSessionManager.remainingSeconds.value
                        )
                    }
                }
            }, captureHandler)

            val metrics = resources.displayMetrics
            val targetWidth = (metrics.widthPixels / 2).coerceAtLeast(360)
            val targetHeight = (metrics.heightPixels / 2).coerceAtLeast(640)
            val densityDpi = metrics.densityDpi

            val reader = ImageReader.newInstance(
                targetWidth,
                targetHeight,
                PixelFormat.RGBA_8888,
                2
            )
            imageReader = reader

            reader.setOnImageAvailableListener({ r ->
                val now = System.currentTimeMillis()
                val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    if (now - lastFrameCaptureMs < FRAME_INTERVAL_MS) {
                        return@setOnImageAvailableListener
                    }
                    lastFrameCaptureMs = now
                    val planes = image.planes
                    if (planes.isNotEmpty()) {
                        val buffer = planes[0].buffer
                        val pixelStride = planes[0].pixelStride
                        val rowStride = planes[0].rowStride
                        val rowPadding = rowStride - pixelStride * targetWidth
                        val rawBitmap = Bitmap.createBitmap(
                            targetWidth + rowPadding / pixelStride,
                            targetHeight,
                            Bitmap.Config.ARGB_8888
                        )
                        rawBitmap.copyPixelsFromBuffer(buffer)
                        val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, targetWidth, targetHeight)
                        if (cropped != rawBitmap) {
                            rawBitmap.recycle()
                        }
                        JoyrideSessionManager.updateScreenFrame(cropped)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Frame capture skipped", e)
                } finally {
                    image.close()
                }
            }, captureHandler)

            virtualDisplay = projection.createVirtualDisplay(
                "JetpackScreenShare",
                targetWidth,
                targetHeight,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                captureHandler
            )
        } catch (e: Exception) {
            Log.e(TAG, "Unable to initialize MediaProjection", e)
            isScreenActive = false
            tearDownProjection()
        }
    }

    private fun startCountdownTimer() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            var remaining = JoyrideSessionManager.MAX_SESSION_SECONDS
            while (isActive && remaining > 0) {
                delay(1_000L)
                remaining -= 1
                JoyrideSessionManager.updateRemainingSeconds(this@JoyrideForegroundService, remaining)
                if (remaining % 5 == 0 || remaining <= 10) {
                    updateNotification(remaining)
                }
            }
            if (isActive && remaining <= 0) {
                Log.i(TAG, "10-minute session safeguard reached; ending Jetpack session.")
                stopSession()
            }
        }
    }

    private fun stopSession() {
        timerJob?.cancel()
        tearDownProjection()
        JoyrideSessionManager.setSessionState(
            context = this,
            active = false
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun tearDownProjection() {
        try {
            virtualDisplay?.release()
            virtualDisplay = null
            imageReader?.close()
            imageReader = null
            mediaProjection?.stop()
            mediaProjection = null
        } catch (e: Exception) {
            Log.w(TAG, "Error tearing down projection", e)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(remainingSeconds: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(remainingSeconds))
    }

    private fun buildNotification(remainingSeconds: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_COPILOT, true)
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, JoyrideForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val modes = buildList {
            if (isScreenActive) add("Screen")
            if (isMicActive) add("Mic")
        }.joinToString(" + ").ifBlank { "Copilot" }

        val timeText = JoyrideSessionManager.formatCountdown(remainingSeconds)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_joyride)
            .setContentTitle("Jetpack Live • $timeText")
            .setContentText("Sharing $modes • Auto-stops at 10:00")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPendingIntent)
            .addAction(0, getString(R.string.action_stop), stopPendingIntent)
            .build()
    }

    override fun onDestroy() {
        timerJob?.cancel()
        tearDownProjection()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "JoyrideFgService"
        private const val CHANNEL_ID = "joyride_live_session"
        private const val NOTIFICATION_ID = 4201
        private const val FRAME_INTERVAL_MS = 1_500L

        const val ACTION_START = "com.example.joyride.ACTION_START"
        const val ACTION_STOP = "com.example.joyride.ACTION_STOP"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"

        fun startSession(
            context: Context,
            projectionResultCode: Int = Activity.RESULT_CANCELED,
            projectionData: Intent? = null
        ) {
            val intent = Intent(context, JoyrideForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, projectionResultCode)
                if (projectionData != null) {
                    putExtra(EXTRA_PROJECTION_DATA, projectionData)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopSession(context: Context) {
            val intent = Intent(context, JoyrideForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
