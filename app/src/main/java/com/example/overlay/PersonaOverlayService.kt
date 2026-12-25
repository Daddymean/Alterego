package com.example.overlay

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.MainActivity
import com.example.R
import com.example.data.database.PersonaState
import com.example.data.grim.GrimSomaticBridge
import com.example.data.grim.GrimSpokenSourcingParser
import com.example.data.grim.GrimVoiceNoteStructurer
import com.example.data.grim.grimLocalCommand
import com.example.data.repository.PersonaRepository
import com.example.util.TtsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/**
 * System-wide floating overlay service that displays ONLY the user's active second persona
 * floating over all other screens on the device — no input fields, no menus, no settings.
 *
 * Capabilities:
 * - Tap to talk face-to-face; optional hands-free continuous conversation loop after replies.
 * - Real-time visual mood reactions driven by latest mood logs & spoken emotional tone.
 * - Pinch with two fingers to resize; drag to snap magnetically to screen edges or half-tuck off-screen.
 * - Say "Save this to my journal..." anytime to log a mood-tagged entry, update Memory & Context, and sync to Firebase.
 * - Long-press (or tap "Hide Overlay" in the notification) to dismiss.
 */
class PersonaOverlayService :
    Service(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var windowManager: WindowManager
    private lateinit var personaRepository: PersonaRepository
    private lateinit var ttsManager: TtsManager

    private var overlayRoot: FrameLayout? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var snapAnimator: ValueAnimator? = null
    private var activeReplyJob: Job? = null

    private val activePersonaState = MutableStateFlow(PersonaState())
    private val totalXpState = MutableStateFlow(120)
    private val conversationState = MutableStateFlow(OverlayConversationState.IDLE)
    private val baselineMoodEmotion = MutableStateFlow(OverlayMoodEmotion.CURIOUS)
    private val activeMoodEmotion = MutableStateFlow(OverlayMoodEmotion.CURIOUS)
    private val isTuckedState = MutableStateFlow(false)
    private val isContinuousSessionActive = MutableStateFlow(false)
    private val journalSavedPulseState = MutableStateFlow(false)

    private var tuckSide: Int = 0 // -1 = left edge, 0 = untucked, 1 = right edge
    private var lastUserUtterance: String = ""
    private var consecutiveSilenceErrors: Int = 0
    private var wasTtsSpeaking: Boolean = false

    private val listeningWatchdogRunnable = Runnable {
        if (conversationState.value == OverlayConversationState.LISTENING) {
            Log.w(TAG, "SpeechRecognizer watchdog fired; resetting to IDLE")
            stopListening()
            conversationState.value = OverlayConversationState.IDLE
        }
    }

    private val autoResumeListeningRunnable = Runnable {
        if (isContinuousSessionActive.value &&
            OverlayPreferences.settings.value.continuousConversationEnabled &&
            conversationState.value == OverlayConversationState.IDLE &&
            !isTuckedState.value
        ) {
            startVoiceListening()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        OverlayPreferences.ensureLoaded(applicationContext)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        personaRepository = PersonaRepository(applicationContext)
        ttsManager = TtsManager(applicationContext)

        observePersonaMoodAndVoice()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_OVERLAY -> {
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_CONTINUOUS -> {
                val updated = OverlayPreferences.update(applicationContext) { current ->
                    current.copy(continuousConversationEnabled = !current.continuousConversationEnabled)
                }
                if (!updated.continuousConversationEnabled) {
                    isContinuousSessionActive.value = false
                    mainHandler.removeCallbacks(autoResumeListeningRunnable)
                }
                refreshForegroundNotification()
                return START_STICKY
            }
        }

        if (!canDrawOverlays(this)) {
            Log.w(TAG, "SYSTEM_ALERT_WINDOW not granted; stopping overlay service.")
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundNotification()

        if (overlayRoot == null) {
            attachOverlayWindow()
        }

        _isRunning.value = true

        val checkInPrompt = intent?.getStringExtra(EXTRA_CHECKIN_PROMPT)?.trim().orEmpty()
        if (checkInPrompt.isNotBlank()) {
            deliverProactiveCheckInPrompt(checkInPrompt)
        }

        return START_STICKY
    }

    private fun deliverProactiveCheckInPrompt(prompt: String) {
        if (isTuckedState.value) {
            untuckFromEdge()
        }
        mainHandler.removeCallbacks(autoResumeListeningRunnable)
        stopListening()
        if (OverlayPreferences.settings.value.continuousConversationEnabled) {
            isContinuousSessionActive.value = true
        }
        mainHandler.postDelayed({
            conversationState.value = OverlayConversationState.SPEAKING
            ttsManager.speak(prompt)
        }, 450L)
    }

    private fun observePersonaMoodAndVoice() {
        serviceScope.launch {
            personaRepository.ensureInitialPersonaState()
        }
        serviceScope.launch {
            personaRepository.personaState.filterNotNull().collect { state ->
                activePersonaState.value = state
                ttsManager.applyVoiceConfig(
                    voiceName = state.voiceName,
                    pitch = state.voicePitch,
                    speed = state.voiceSpeed,
                    archetypeNote = "${state.archetypeName}: ${state.communicationBio.take(60)}"
                )
                refreshForegroundNotification()
            }
        }
        serviceScope.launch {
            personaRepository.userGrowthStats.filterNotNull().collect { stats ->
                totalXpState.value = stats.totalXp
            }
        }
        serviceScope.launch {
            personaRepository.dailyMoodLogs.collect { logs ->
                val latest = logs.firstOrNull()
                val inferred = OverlayMoodEmotion.fromMoodLog(latest?.moodLabel, latest?.moodScore)
                baselineMoodEmotion.value = inferred
                if (conversationState.value == OverlayConversationState.IDLE) {
                    activeMoodEmotion.value = inferred
                }
            }
        }
        serviceScope.launch {
            OverlayPreferences.settings.collect { settings ->
                if (!settings.continuousConversationEnabled) {
                    isContinuousSessionActive.value = false
                    mainHandler.removeCallbacks(autoResumeListeningRunnable)
                }
                refreshForegroundNotification()
            }
        }
        serviceScope.launch {
            ttsManager.isSpeaking.collect { speaking ->
                if (speaking) {
                    wasTtsSpeaking = true
                    mainHandler.removeCallbacks(autoResumeListeningRunnable)
                    conversationState.value = OverlayConversationState.SPEAKING
                } else {
                    val justFinishedSpeaking = wasTtsSpeaking
                    wasTtsSpeaking = false
                    if (conversationState.value == OverlayConversationState.SPEAKING) {
                        conversationState.value = OverlayConversationState.IDLE
                    }
                    if (justFinishedSpeaking &&
                        isContinuousSessionActive.value &&
                        OverlayPreferences.settings.value.continuousConversationEnabled &&
                        !isTuckedState.value
                    ) {
                        mainHandler.removeCallbacks(autoResumeListeningRunnable)
                        mainHandler.postDelayed(autoResumeListeningRunnable, CONTINUOUS_TURN_PAUSE_MS)
                    }
                }
            }
        }
    }

    private fun startForegroundNotification() {
        createNotificationChannel()
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Foreground start fallback: ${e.message}")
            try {
                startForeground(NOTIFICATION_ID, notification)
            } catch (nested: Exception) {
                Log.e(TAG, "Unable to enter foreground mode: ${nested.message}")
            }
        }
    }

    private fun refreshForegroundNotification() {
        if (!_isRunning.value) return
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Onscreen Persona Overlay",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps your second persona floating over other screens."
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, PersonaOverlayService::class.java).apply {
            action = ACTION_STOP_OVERLAY
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleContinuousIntent = Intent(this, PersonaOverlayService::class.java).apply {
            action = ACTION_TOGGLE_CONTINUOUS
        }
        val toggleContinuousPending = PendingIntent.getService(
            this,
            2,
            toggleContinuousIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val continuousOn = OverlayPreferences.settings.value.continuousConversationEnabled
        val continuousActionLabel = if (continuousOn) "Hands-Free: ON" else "Hands-Free: OFF"
        val subtitle = if (continuousOn) {
            "Hands-free active • Tap to talk, pinch to resize, drag edge to tuck."
        } else {
            "Tap to talk, pinch to resize, drag edge to tuck, or long-press to hide."
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("${activePersonaState.value.name} is onscreen")
            .setContentText(subtitle)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, continuousActionLabel, toggleContinuousPending)
            .addAction(0, "Hide Overlay", stopPending)
            .build()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOverlayWindow() {
        val displayMetrics = resources.displayMetrics
        val density = displayMetrics.density
        val defaultStagePx = (188f * density * OverlayPreferences.settings.value.overlayScale).toInt()
        val edgeMarginPx = (8f * density).toInt()
        val initialX = (displayMetrics.widthPixels - defaultStagePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val initialY = (displayMetrics.heightPixels * 0.24f).toInt()

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }
        overlayParams = params

        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val persona by activePersonaState.collectAsState()
                val xp by totalXpState.collectAsState()
                val convState by conversationState.collectAsState()
                val speaking by ttsManager.isSpeaking.collectAsState()
                val mood by activeMoodEmotion.collectAsState()
                val settings by OverlayPreferences.settings.collectAsState()
                val tucked by isTuckedState.collectAsState()
                val continuousLive by isContinuousSessionActive.collectAsState()
                val journalPulse by journalSavedPulseState.collectAsState()

                FloatingOnscreenPersona(
                    persona = persona,
                    totalXp = xp,
                    conversationState = convState,
                    isSpeaking = speaking,
                    moodEmotion = mood,
                    moodReactionsEnabled = settings.moodReactionsEnabled,
                    overlayScale = settings.overlayScale,
                    isTucked = tucked,
                    isContinuousActive = continuousLive && settings.continuousConversationEnabled,
                    journalSavedPulse = journalPulse
                )
            }
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var touchDownRawX = 0f
        var touchDownRawY = 0f
        var isDragging = false
        var isPinching = false
        var longPressHandled = false

        val longPressRunnable = Runnable {
            longPressHandled = true
            stopSelf()
        }

        val scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                    isPinching = true
                    mainHandler.removeCallbacks(longPressRunnable)
                    snapAnimator?.cancel()
                    return true
                }

                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val factor = detector.scaleFactor
                    if (factor.isFinite() && factor > 0.2f && factor < 5f) {
                        OverlayPreferences.update(applicationContext) { current ->
                            current.copy(
                                overlayScale = (current.overlayScale * factor)
                                    .coerceIn(OverlayPreferences.MIN_SCALE, OverlayPreferences.MAX_SCALE)
                            )
                        }
                    }
                    return true
                }
            }
        )

        val container = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setViewTreeLifecycleOwner(this@PersonaOverlayService)
            setViewTreeViewModelStoreOwner(this@PersonaOverlayService)
            setViewTreeSavedStateRegistryOwner(this@PersonaOverlayService)
            addView(composeView)

            setOnTouchListener { _, event ->
                val currentParams = overlayParams ?: return@setOnTouchListener false
                scaleDetector.onTouchEvent(event)

                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        snapAnimator?.cancel()
                        startX = currentParams.x
                        startY = currentParams.y
                        touchDownRawX = event.rawX
                        touchDownRawY = event.rawY
                        isDragging = false
                        isPinching = false
                        longPressHandled = false
                        mainHandler.postDelayed(longPressRunnable, LONG_PRESS_DISMISS_MS)
                        true
                    }

                    MotionEvent.ACTION_POINTER_DOWN -> {
                        isPinching = true
                        mainHandler.removeCallbacks(longPressRunnable)
                        true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        if (isPinching || event.pointerCount > 1) {
                            return@setOnTouchListener true
                        }
                        val dx = event.rawX - touchDownRawX
                        val dy = event.rawY - touchDownRawY
                        if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            isDragging = true
                            mainHandler.removeCallbacks(longPressRunnable)
                        }
                        if (isDragging) {
                            currentParams.x = startX + dx.toInt()
                            currentParams.y = startY + dy.toInt()
                            safeUpdateLayout(this, currentParams)
                        }
                        true
                    }

                    MotionEvent.ACTION_UP -> {
                        mainHandler.removeCallbacks(longPressRunnable)
                        when {
                            isPinching -> {
                                if (OverlayPreferences.settings.value.edgeSnapEnabled && !isTuckedState.value) {
                                    snapToEdgeOrHalfTuck(this, currentParams)
                                }
                            }

                            isDragging -> {
                                if (OverlayPreferences.settings.value.edgeSnapEnabled) {
                                    snapToEdgeOrHalfTuck(this, currentParams)
                                }
                            }

                            !longPressHandled -> {
                                onPersonaTapped()
                            }
                        }
                        isPinching = false
                        isDragging = false
                        true
                    }

                    MotionEvent.ACTION_CANCEL -> {
                        mainHandler.removeCallbacks(longPressRunnable)
                        isPinching = false
                        isDragging = false
                        true
                    }

                    else -> false
                }
            }
        }

        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        try {
            windowManager.addView(container, params)
            overlayRoot = container
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach persona overlay window", e)
            stopSelf()
        }
    }

    private fun snapToEdgeOrHalfTuck(view: FrameLayout, params: WindowManager.LayoutParams) {
        val metrics = resources.displayMetrics
        val density = metrics.density
        val screenWidth = metrics.widthPixels
        val screenHeight = metrics.heightPixels
        val fallbackSize = (188f * density * OverlayPreferences.settings.value.overlayScale).toInt()
        val viewWidth = view.width.takeIf { it > 0 } ?: fallbackSize
        val viewHeight = view.height.takeIf { it > 0 } ?: fallbackSize
        val marginPx = (8f * density).toInt()

        val safeTop = (40f * density).toInt()
        val safeBottom = (screenHeight - viewHeight - (56f * density).toInt()).coerceAtLeast(safeTop)
        val targetY = params.y.coerceIn(safeTop, safeBottom)

        val leftTuckThreshold = -(viewWidth * 0.24f)
        val rightTuckThreshold = screenWidth - (viewWidth * 0.76f)

        val targetX: Int
        when {
            params.x < leftTuckThreshold -> {
                targetX = -(viewWidth * 0.48f).toInt()
                isTuckedState.value = true
                tuckSide = -1
                isContinuousSessionActive.value = false
                mainHandler.removeCallbacks(autoResumeListeningRunnable)
                stopListening()
            }

            params.x > rightTuckThreshold -> {
                targetX = (screenWidth - (viewWidth * 0.52f)).toInt()
                isTuckedState.value = true
                tuckSide = 1
                isContinuousSessionActive.value = false
                mainHandler.removeCallbacks(autoResumeListeningRunnable)
                stopListening()
            }

            else -> {
                val centerX = params.x + (viewWidth / 2f)
                targetX = if (centerX < screenWidth / 2f) {
                    marginPx
                } else {
                    (screenWidth - viewWidth - marginPx).coerceAtLeast(marginPx)
                }
                isTuckedState.value = false
                tuckSide = 0
            }
        }

        animateWindowPosition(view, params, targetX, targetY)
    }

    private fun untuckFromEdge() {
        val view = overlayRoot ?: return
        val params = overlayParams ?: return
        val metrics = resources.displayMetrics
        val density = metrics.density
        val screenWidth = metrics.widthPixels
        val fallbackSize = (188f * density * OverlayPreferences.settings.value.overlayScale).toInt()
        val viewWidth = view.width.takeIf { it > 0 } ?: fallbackSize
        val marginPx = (8f * density).toInt()

        val targetX = if (tuckSide < 0) {
            marginPx
        } else {
            (screenWidth - viewWidth - marginPx).coerceAtLeast(marginPx)
        }
        isTuckedState.value = false
        tuckSide = 0
        animateWindowPosition(view, params, targetX, params.y)
    }

    private fun animateWindowPosition(
        view: FrameLayout,
        params: WindowManager.LayoutParams,
        targetX: Int,
        targetY: Int
    ) {
        snapAnimator?.cancel()
        val startX = params.x
        val startY = params.y
        snapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                params.x = (startX + (targetX - startX) * f).toInt()
                params.y = (startY + (targetY - startY) * f).toInt()
                safeUpdateLayout(view, params)
            }
            start()
        }
    }

    private fun safeUpdateLayout(view: FrameLayout, params: WindowManager.LayoutParams) {
        try {
            if (view.isAttachedToWindow) {
                windowManager.updateViewLayout(view, params)
            }
        } catch (_: Exception) {
        }
    }

    private fun onPersonaTapped() {
        if (isTuckedState.value) {
            untuckFromEdge()
            return
        }

        when (conversationState.value) {
            OverlayConversationState.LISTENING -> {
                isContinuousSessionActive.value = false
                mainHandler.removeCallbacks(autoResumeListeningRunnable)
                stopListening()
                conversationState.value = OverlayConversationState.IDLE
            }

            OverlayConversationState.SPEAKING -> {
                mainHandler.removeCallbacks(autoResumeListeningRunnable)
                ttsManager.stop()
                isContinuousSessionActive.value = OverlayPreferences.settings.value.continuousConversationEnabled
                startVoiceListening()
            }

            OverlayConversationState.THINKING -> {
                activeReplyJob?.cancel()
                activeReplyJob = null
                isContinuousSessionActive.value = false
                mainHandler.removeCallbacks(autoResumeListeningRunnable)
                stopListening()
                conversationState.value = OverlayConversationState.IDLE
            }

            OverlayConversationState.IDLE -> {
                consecutiveSilenceErrors = 0
                isContinuousSessionActive.value = OverlayPreferences.settings.value.continuousConversationEnabled
                startVoiceListening()
            }
        }
    }

    private fun startVoiceListening() {
        val hasAudioPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasAudioPermission) {
            isContinuousSessionActive.value = false
            ttsManager.speak("Please enable microphone access in Mirror Persona so I can hear you.")
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            isContinuousSessionActive.value = false
            ttsManager.speak("I am here with you. Voice recognition is unavailable on this device.")
            return
        }

        mainHandler.removeCallbacks(autoResumeListeningRunnable)
        stopListening()
        conversationState.value = OverlayConversationState.LISTENING

        try {
            val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    conversationState.value = OverlayConversationState.LISTENING
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    mainHandler.removeCallbacks(listeningWatchdogRunnable)
                    if (conversationState.value == OverlayConversationState.LISTENING) {
                        conversationState.value = OverlayConversationState.THINKING
                    }
                }

                override fun onError(error: Int) {
                    mainHandler.removeCallbacks(listeningWatchdogRunnable)
                    Log.w(TAG, "Overlay SpeechRecognizer error code=$error")
                    if (conversationState.value == OverlayConversationState.LISTENING ||
                        conversationState.value == OverlayConversationState.THINKING
                    ) {
                        conversationState.value = OverlayConversationState.IDLE
                    }

                    val isSilenceTimeout = error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    if (isSilenceTimeout &&
                        isContinuousSessionActive.value &&
                        OverlayPreferences.settings.value.continuousConversationEnabled
                    ) {
                        consecutiveSilenceErrors++
                        if (consecutiveSilenceErrors >= MAX_CONTINUOUS_SILENCE_RETRIES) {
                            isContinuousSessionActive.value = false
                            consecutiveSilenceErrors = 0
                        }
                    } else if (!isSilenceTimeout) {
                        isContinuousSessionActive.value = false
                    }
                }

                override fun onResults(results: Bundle?) {
                    mainHandler.removeCallbacks(listeningWatchdogRunnable)
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    if (spoken.isBlank()) {
                        conversationState.value = OverlayConversationState.IDLE
                    } else {
                        consecutiveSilenceErrors = 0
                        respondToSpokenInput(spoken)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            recognizer.startListening(recognizerIntent)
            mainHandler.postDelayed(listeningWatchdogRunnable, LISTENING_WATCHDOG_MS)
        } catch (e: Exception) {
            mainHandler.removeCallbacks(listeningWatchdogRunnable)
            Log.e(TAG, "Failed to start voice recognition", e)
            isContinuousSessionActive.value = false
            conversationState.value = OverlayConversationState.IDLE
        }
    }

    private fun respondToSpokenInput(spokenText: String) {
        val settings = OverlayPreferences.settings.value

        if (VoiceJournalIntentParser.isStopConversationCommand(spokenText)) {
            isContinuousSessionActive.value = false
            mainHandler.removeCallbacks(autoResumeListeningRunnable)
            conversationState.value = OverlayConversationState.SPEAKING
            ttsManager.speak("Paused hands-free listening. Tap me anytime you want to talk.")
            return
        }

        // Shift visual emotional expression immediately to mirror what the user is expressing
        if (settings.moodReactionsEnabled) {
            activeMoodEmotion.value = OverlayMoodEmotion.fromSpokenText(
                text = spokenText,
                fallback = baselineMoodEmotion.value
            )
        }

        // Offline deterministic field-sourcing fast-path (zero cloud / WAN calls).
        val localCmd = GrimSpokenSourcingParser.toDeterministicCommand(spokenText)
        if (localCmd != null) {
            val localReply = grimLocalCommand(localCmd)
            if (localReply != null) {
                if (settings.moodReactionsEnabled) {
                    GrimSomaticBridge.latest()?.cue?.let { cue ->
                        activeMoodEmotion.value = OverlayMoodEmotion.fromSomaticCue(cue)
                    }
                }
                conversationState.value = OverlayConversationState.SPEAKING
                ttsManager.speak(localReply.take(260))
                return
            }
        }

        // Offline voice-note-to-structured-record HITL capture (zero automatic memory writes).
        val voiceNoteText = VoiceJournalIntentParser.parseVoiceNoteCommand(spokenText)
        if (voiceNoteText != null) {
            val captured = GrimVoiceNoteStructurer.capture(voiceNoteText)
            triggerJournalSavedPulse()
            conversationState.value = OverlayConversationState.SPEAKING
            ttsManager.speak(captured.summary.take(260))
            return
        }

        // Voice-to-Journal Capture from Anywhere
        if (settings.voiceJournalCaptureEnabled) {
            val journalIntent = VoiceJournalIntentParser.parse(spokenText)
            if (journalIntent.isJournalCapture) {
                val contentToSave = if (journalIntent.capturePreviousUtterance) {
                    lastUserUtterance.trim()
                } else {
                    journalIntent.content
                }
                if (contentToSave.isBlank()) {
                    conversationState.value = OverlayConversationState.SPEAKING
                    ttsManager.speak("Tell me what you'd like saved, like 'Save this to my journal' followed by your thought.")
                    return
                }
                val (moodLabel, moodScore) = if (journalIntent.capturePreviousUtterance) {
                    VoiceJournalIntentParser.inferMoodFromSpokenText(contentToSave)
                } else {
                    journalIntent.inferredMoodLabel to journalIntent.inferredMoodScore
                }

                conversationState.value = OverlayConversationState.THINKING
                activeReplyJob?.cancel()
                activeReplyJob = serviceScope.launch {
                    try {
                        val capture = personaRepository.captureVoiceJournalFromOverlay(
                            spokenContent = contentToSave,
                            moodHint = moodLabel,
                            moodScore = moodScore
                        )
                        if (settings.moodReactionsEnabled) {
                            activeMoodEmotion.value = OverlayMoodEmotion.fromMoodLog(capture.moodTag, moodScore)
                        }
                        triggerJournalSavedPulse()
                        conversationState.value = OverlayConversationState.SPEAKING
                        ttsManager.speak(capture.spokenConfirmation)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Voice journal capture failed", e)
                        conversationState.value = OverlayConversationState.SPEAKING
                        ttsManager.speak("I couldn't save that journal note right now. Please try again.")
                    }
                }
                return
            }
        }

        lastUserUtterance = spokenText
        conversationState.value = OverlayConversationState.THINKING
        activeReplyJob?.cancel()
        activeReplyJob = serviceScope.launch {
            try {
                val reply = personaRepository.sendChatMessageAndReturnReply(spokenText)
                if (reply.isNotBlank()) {
                    if (settings.moodReactionsEnabled) {
                        activeMoodEmotion.value = OverlayMoodEmotion.fromSpokenText(
                            text = spokenText,
                            fallback = OverlayMoodEmotion.fromSpokenText(reply, baselineMoodEmotion.value)
                        )
                    }
                    conversationState.value = OverlayConversationState.SPEAKING
                    ttsManager.speak(reply)
                } else {
                    conversationState.value = OverlayConversationState.IDLE
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to generate overlay reply", e)
                conversationState.value = OverlayConversationState.IDLE
            }
        }
    }

    private fun triggerJournalSavedPulse() {
        serviceScope.launch {
            journalSavedPulseState.value = true
            delay(2400L)
            journalSavedPulseState.value = false
        }
    }

    private fun stopListening() {
        mainHandler.removeCallbacks(listeningWatchdogRunnable)
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
    }

    override fun onDestroy() {
        _isRunning.value = false
        isContinuousSessionActive.value = false
        activeReplyJob?.cancel()
        activeReplyJob = null
        snapAnimator?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        stopListening()
        ttsManager.shutdown()

        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)

        overlayRoot?.let { root ->
            try {
                windowManager.removeView(root)
            } catch (_: Exception) {
            }
        }
        overlayRoot = null
        store.clear()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PersonaOverlayService"
        private const val CHANNEL_ID = "mirror_persona_overlay_channel"
        private const val NOTIFICATION_ID = 4102
        private const val LONG_PRESS_DISMISS_MS = 750L
        private const val CONTINUOUS_TURN_PAUSE_MS = 550L
        private const val LISTENING_WATCHDOG_MS = 15_000L
        private const val MAX_CONTINUOUS_SILENCE_RETRIES = 2

        const val ACTION_STOP_OVERLAY = "com.example.overlay.ACTION_STOP_OVERLAY"
        const val ACTION_TOGGLE_CONTINUOUS = "com.example.overlay.ACTION_TOGGLE_CONTINUOUS"
        const val EXTRA_CHECKIN_PROMPT = "com.example.overlay.EXTRA_CHECKIN_PROMPT"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun canDrawOverlays(context: Context): Boolean {
            return Settings.canDrawOverlays(context)
        }

        fun createOverlayPermissionIntent(context: Context): Intent {
            return Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        fun start(context: Context) {
            val intent = Intent(context, PersonaOverlayService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun startWithCheckInPrompt(context: Context, prompt: String) {
            val intent = Intent(context, PersonaOverlayService::class.java).apply {
                putExtra(EXTRA_CHECKIN_PROMPT, prompt)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, PersonaOverlayService::class.java).apply {
                action = ACTION_STOP_OVERLAY
            }
            context.stopService(intent)
        }
    }
}
