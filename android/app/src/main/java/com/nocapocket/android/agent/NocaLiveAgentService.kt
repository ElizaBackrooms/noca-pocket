package com.nocapocket.android.agent

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.nocapocket.android.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Persistent Foreground Service (foregroundServiceType="microphone|dataSync") that keeps
 * the Live Voice Call microphone, Text-to-Speech, call timer, and floating control overlay
 * running continuously even when NOCA Pocket opens Chrome, YouTube, Messages, or any other app.
 *
 * This fixes Android 11–15 background microphone suspension so NOCA behaves like a true
 * full-device Android agent (NVIDIA NOCA/NOVA style) across every app on the phone.
 */
class NocaLiveAgentService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var callTimerJob: Job? = null
    private var callRearmJob: Job? = null
    private var voiceController: NocaVoiceController? = null
    private var observerJobs: MutableList<Job> = mutableListOf()
    private var transientErrorCount = 0

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        // Ensure application-scoped coordinator is bound even if Android restarted this service without MainActivity
        NocaAgentCoordinator.getInstance(applicationContext)
        ensureNotificationChannel()
        voiceController = NocaVoiceController(applicationContext)
        bindVoiceFlows()
        NocaAccessibilityService.onForegroundPackageChanged = { pkg ->
            syncOverlayVisibility(pkg)
        }
        NocaAccessibilityService.onOverlayMicTap = {
            interruptOrListen()
        }
        NocaAccessibilityService.onOverlayEndTap = {
            endCallInternal(announce = false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_CALL -> {
                enterForeground()
                startCallInternal()
            }

            ACTION_END_CALL -> {
                endCallInternal(announce = false)
            }

            ACTION_INTERRUPT -> {
                interruptOrListen()
            }

            ACTION_KEEP_ALIVE_TASK -> {
                enterForeground(includeMic = _isCallActive.value)
                updateNotificationAndOverlay()
            }

            else -> {
                if (_isCallActive.value) {
                    enterForeground()
                    updateNotificationAndOverlay()
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        callTimerJob?.cancel()
        callRearmJob?.cancel()
        observerJobs.forEach { it.cancel() }
        observerJobs.clear()
        releaseWakeLock()
        NocaAccessibilityService.instance?.hideOverlay()
        NocaAccessibilityService.onForegroundPackageChanged = null
        NocaAccessibilityService.onOverlayMicTap = null
        NocaAccessibilityService.onOverlayEndTap = null
        voiceController?.release()
        voiceController = null
        _isServiceRunning.value = false
        _isCallActive.value = false
        _voicePhase.value = VoicePhase.IDLE
        _partialTranscript.value = ""
        _rmsLevel.value = 0f
        if (activeInstance === this) activeInstance = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun enterForeground(includeMic: Boolean = true) {
        val notification = buildNotification()
        val hasMicPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                if (includeMic && hasMicPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                startForeground(NOTIFICATION_ID, notification, types)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            _isServiceRunning.value = true
        }.onFailure {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                _isServiceRunning.value = true
            }
        }
        acquireWakeLock()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NocaPocket:LiveCallLock").apply {
            setReferenceCounted(false)
            acquire(30 * 60 * 1000L) // Safety 30-min cap
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun bindVoiceFlows() {
        val vc = voiceController ?: return
        observerJobs.add(serviceScope.launch {
            vc.voicePhase.collect { phase ->
                _voicePhase.value = phase
                updateNotificationAndOverlay()
            }
        })
        observerJobs.add(serviceScope.launch {
            vc.isSpeaking.collect { speaking -> _isSpeaking.value = speaking }
        })
        observerJobs.add(serviceScope.launch {
            vc.partialTranscript.collect { text ->
                _partialTranscript.value = text
                if (text.isNotBlank()) updateNotificationAndOverlay()
            }
        })
        observerJobs.add(serviceScope.launch {
            vc.rmsLevel.collect { rms -> _rmsLevel.value = rms }
        })
        observerJobs.add(serviceScope.launch {
            vc.voiceError.collect { err -> _voiceError.value = err }
        })
    }

    private fun startCallInternal() {
        transientErrorCount = 0
        _callDurationSeconds.value = 0
        _isCallActive.value = true
        voiceController?.clearError()
        startCallTimer()
        syncOverlayVisibility(NocaAccessibilityService.activePackage.value)
        listenNextTurn(delayMs = 150L)
    }

    private fun endCallInternal(announce: Boolean) {
        callTimerJob?.cancel()
        callTimerJob = null
        callRearmJob?.cancel()
        callRearmJob = null
        transientErrorCount = 0
        _isCallActive.value = false
        _callDurationSeconds.value = 0
        _isTaskExecuting.value = false
        onCancelTaskRequested?.invoke()
        voiceController?.setThinking(false)
        voiceController?.stopListening(commitPartialIfPresent = false)
        if (!announce) {
            voiceController?.stopSpeaking()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            val vc = voiceController
            if (vc != null) {
                vc.speakReply("Call ended.") {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                serviceScope.launch {
                    delay(2200L)
                    if (!_isCallActive.value && !_isTaskExecuting.value) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            } else {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        NocaAccessibilityService.instance?.hideOverlay()
        releaseWakeLock()
    }

    private fun interruptOrListen() {
        if (!_isCallActive.value) {
            enterForeground()
            startCallInternal()
            return
        }
        callRearmJob?.cancel()
        voiceController?.stopSpeaking()
        if (_voicePhase.value == VoicePhase.LISTENING) {
            voiceController?.stopListening(commitPartialIfPresent = true)
        } else {
            listenNextTurn(delayMs = 120L)
        }
    }

    private fun startCallTimer() {
        callTimerJob?.cancel()
        callTimerJob = serviceScope.launch {
            while (isActive && _isCallActive.value) {
                delay(1000L)
                if (_isCallActive.value) {
                    _callDurationSeconds.value += 1
                    updateNotificationAndOverlay()
                }
            }
        }
    }

    fun listenNextTurn(delayMs: Long = 350L) {
        callRearmJob?.cancel()
        callRearmJob = serviceScope.launch {
            delay(delayMs)
            if (!_isCallActive.value || _isTaskExecuting.value) return@launch
            val vc = voiceController ?: return@launch
            val started = vc.startInlineListening(
                preferOffline = preferOfflineProvider?.invoke() ?: false,
                onSilenceOrNoMatch = {
                    if (_isCallActive.value && !_isTaskExecuting.value) {
                        listenNextTurn(delayMs = 500L)
                    }
                },
                onTransientError = { _ ->
                    // When switching apps (e.g. Chrome grabs audio briefly), calmly retry instead of dropping the call
                    if (_isCallActive.value && !_isTaskExecuting.value) {
                        transientErrorCount += 1
                        val backoff = (650L * transientErrorCount).coerceAtMost(2600L)
                        listenNextTurn(delayMs = backoff)
                    }
                },
                onFinalResult = { spoken ->
                    transientErrorCount = 0
                    val cleaned = spoken.trim()
                    if (cleaned.isEmpty()) {
                        listenNextTurn(delayMs = 400L)
                    } else if (isHangUpCommand(cleaned)) {
                        endCallInternal(announce = true)
                    } else {
                        val handler = onSpokenCommand
                        if (handler != null) {
                            handler(cleaned)
                        } else {
                            listenNextTurn(delayMs = 500L)
                        }
                    }
                }
            )
            if (!started && _isCallActive.value) {
                listenNextTurn(delayMs = 900L)
            }
        }
    }

    fun setTaskExecuting(running: Boolean, statusLabel: String = "Working on it…") {
        _isTaskExecuting.value = running
        _liveStatusText.value = statusLabel
        voiceController?.setThinking(running)
        if (running) {
            callRearmJob?.cancel()
            voiceController?.stopListening(commitPartialIfPresent = false)
        }
        updateNotificationAndOverlay()
    }

    fun speakAndMaybeResume(text: String, forceSpeak: Boolean) {
        val vc = voiceController
        if (vc == null) {
            if (_isCallActive.value && !_isTaskExecuting.value) listenNextTurn(350L)
            return
        }
        if (forceSpeak || _isCallActive.value) {
            vc.speakReply(text) {
                if (_isCallActive.value && !_isTaskExecuting.value) {
                    listenNextTurn(delayMs = 450L)
                }
            }
        } else if (_isCallActive.value && !_isTaskExecuting.value) {
            listenNextTurn(delayMs = 400L)
        }
    }

    fun speakOnce(text: String) {
        voiceController?.speakReply(text)
    }

    fun stopSpeaking() {
        voiceController?.stopSpeaking()
    }

    fun clearError() {
        voiceController?.clearError()
    }

    private fun syncOverlayVisibility(foregroundPkg: String) {
        val svc = NocaAccessibilityService.instance ?: return
        val inOwnApp = foregroundPkg == packageName
        val shouldShow = (_isCallActive.value || _isTaskExecuting.value) && !inOwnApp
        if (!shouldShow) {
            svc.hideOverlay()
            return
        }
        val detail = when {
            _isTaskExecuting.value -> _liveStatusText.value
            _voicePhase.value == VoicePhase.SPEAKING -> "Speaking reply…"
            _partialTranscript.value.isNotBlank() -> "\"${_partialTranscript.value}\""
            _voicePhase.value == VoicePhase.LISTENING -> "Listening… say \"hang up\" to end"
            else -> "Ready · say next task"
        }
        svc.showOrUpdateOverlay(
            OverlaySnapshot(
                visible = true,
                statusTitle = if (_isCallActive.value) "Live Call" else "NOCA Working",
                statusDetail = detail,
                phase = _voicePhase.value,
                durationSeconds = _callDurationSeconds.value
            )
        )
    }

    private fun updateNotificationAndOverlay() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(NOTIFICATION_ID, buildNotification())
        syncOverlayVisibility(NocaAccessibilityService.activePackage.value)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val endIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, NocaLiveAgentService::class.java).setAction(ACTION_END_CALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val interruptIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, NocaLiveAgentService::class.java).setAction(ACTION_INTERRUPT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = when {
            _isTaskExecuting.value -> _liveStatusText.value
            _voicePhase.value == VoicePhase.LISTENING -> "Listening across apps — tap End Call anytime"
            _voicePhase.value == VoicePhase.SPEAKING -> "Speaking reply…"
            _isCallActive.value -> "Live Call connected"
            else -> "Running task in background"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(if (_isCallActive.value) "NOCA Pocket · Live Call" else "NOCA Pocket")
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, if (_voicePhase.value == VoicePhase.SPEAKING) "Interrupt" else "Listen", interruptIntent)
            .addAction(0, "End Call", endIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "NOCA Live Call & Device Control",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps your Live Call and phone control active while using other apps."
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun isHangUpCommand(spoken: String): Boolean {
        val norm = spoken.lowercase().replace(Regex("[^a-z ]"), " ").replace(Regex("\\s+"), " ").trim()
        return norm in setOf(
            "end call",
            "hang up",
            "stop call",
            "end the call",
            "goodbye",
            "bye",
            "bye noca",
            "stop listening",
            "disconnect"
        )
    }

    companion object {
        private const val CHANNEL_ID = "noca_live_call_channel"
        private const val NOTIFICATION_ID = 4401

        const val ACTION_START_CALL = "com.nocapocket.android.action.START_CALL"
        const val ACTION_END_CALL = "com.nocapocket.android.action.END_CALL"
        const val ACTION_INTERRUPT = "com.nocapocket.android.action.INTERRUPT"
        const val ACTION_KEEP_ALIVE_TASK = "com.nocapocket.android.action.KEEP_ALIVE_TASK"

        @Volatile
        var activeInstance: NocaLiveAgentService? = null
            private set

        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        private val _isCallActive = MutableStateFlow(false)
        val isCallActive: StateFlow<Boolean> = _isCallActive.asStateFlow()

        private val _isTaskExecuting = MutableStateFlow(false)
        val isTaskExecuting: StateFlow<Boolean> = _isTaskExecuting.asStateFlow()

        private val _callDurationSeconds = MutableStateFlow(0)
        val callDurationSeconds: StateFlow<Int> = _callDurationSeconds.asStateFlow()

        private val _liveStatusText = MutableStateFlow("Ready")
        val liveStatusText: StateFlow<String> = _liveStatusText.asStateFlow()

        private val _voicePhase = MutableStateFlow(VoicePhase.IDLE)
        val voicePhase: StateFlow<VoicePhase> = _voicePhase.asStateFlow()

        private val _isSpeaking = MutableStateFlow(false)
        val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

        private val _partialTranscript = MutableStateFlow("")
        val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

        private val _rmsLevel = MutableStateFlow(0f)
        val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

        private val _voiceError = MutableStateFlow<String?>(null)
        val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

        var onSpokenCommand: ((String) -> Unit)? = null
        var onCancelTaskRequested: (() -> Unit)? = null
        var preferOfflineProvider: (() -> Boolean)? = null

        fun startLiveCall(context: Context) {
            val intent = Intent(context, NocaLiveAgentService::class.java).setAction(ACTION_START_CALL)
            ContextCompat.startForegroundService(context, intent)
        }

        fun endLiveCall(context: Context, announce: Boolean = false) {
            val inst = activeInstance
            if (inst != null) {
                inst.endCallInternal(announce = announce)
            } else {
                _isCallActive.value = false
                _callDurationSeconds.value = 0
                context.stopService(Intent(context, NocaLiveAgentService::class.java))
            }
        }

        fun interruptLiveCall(context: Context) {
            val inst = activeInstance
            if (inst != null) {
                inst.interruptOrListen()
            } else {
                startLiveCall(context)
            }
        }

        fun keepAliveForTask(context: Context) {
            if (!_isServiceRunning.value) {
                runCatching {
                    val intent = Intent(context, NocaLiveAgentService::class.java)
                        .setAction(ACTION_KEEP_ALIVE_TASK)
                    ContextCompat.startForegroundService(context, intent)
                }
            }
        }
    }
}
