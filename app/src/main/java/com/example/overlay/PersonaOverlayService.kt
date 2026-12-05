package com.example.overlay

import android.Manifest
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
import android.view.ViewConfiguration
import android.view.WindowManager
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
import com.example.data.repository.PersonaRepository
import com.example.util.TtsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
 * Interaction:
 * - Tap the onscreen person to talk face-to-face via voice (SpeechRecognizer -> Gemini + Memory -> Natural Voice TTS).
 * - Drag anywhere on screen to reposition.
 * - Long-press (or tap "Hide" in the ongoing notification) to dismiss.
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

    private val activePersonaState = MutableStateFlow(PersonaState())
    private val totalXpState = MutableStateFlow(120)
    private val conversationState = MutableStateFlow(OverlayConversationState.IDLE)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        personaRepository = PersonaRepository(applicationContext)
        ttsManager = TtsManager(applicationContext)

        observePersonaAndVoice()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_OVERLAY) {
            stopSelf()
            return START_NOT_STICKY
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
        return START_STICKY
    }

    private fun observePersonaAndVoice() {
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
            }
        }
        serviceScope.launch {
            personaRepository.userGrowthStats.filterNotNull().collect { stats ->
                totalXpState.value = stats.totalXp
            }
        }
        serviceScope.launch {
            ttsManager.isSpeaking.collect { speaking ->
                if (speaking) {
                    conversationState.value = OverlayConversationState.SPEAKING
                } else if (conversationState.value == OverlayConversationState.SPEAKING) {
                    conversationState.value = OverlayConversationState.IDLE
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

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("${activePersonaState.value.name} is onscreen")
            .setContentText("Tap your persona to talk, drag to move, or long-press to hide.")
            .setContentIntent(openPending)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Hide Overlay", stopPending)
            .build()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOverlayWindow() {
        val displayMetrics = resources.displayMetrics
        val initialX = (displayMetrics.widthPixels * 0.56f).toInt()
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

                FloatingOnscreenPersona(
                    persona = persona,
                    totalXp = xp,
                    conversationState = convState,
                    isSpeaking = speaking
                )
            }
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var touchDownRawX = 0f
        var touchDownRawY = 0f
        var isDragging = false
        var longPressHandled = false

        val longPressRunnable = Runnable {
            longPressHandled = true
            stopSelf()
        }

        val container = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setViewTreeLifecycleOwner(this@PersonaOverlayService)
            setViewTreeViewModelStoreOwner(this@PersonaOverlayService)
            setViewTreeSavedStateRegistryOwner(this@PersonaOverlayService)
            addView(composeView)

            setOnTouchListener { _, event ->
                val currentParams = overlayParams ?: return@setOnTouchListener false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = currentParams.x
                        startY = currentParams.y
                        touchDownRawX = event.rawX
                        touchDownRawY = event.rawY
                        isDragging = false
                        longPressHandled = false
                        mainHandler.postDelayed(longPressRunnable, LONG_PRESS_DISMISS_MS)
                        true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - touchDownRawX
                        val dy = event.rawY - touchDownRawY
                        if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            isDragging = true
                            mainHandler.removeCallbacks(longPressRunnable)
                        }
                        if (isDragging) {
                            currentParams.x = startX + dx.toInt()
                            currentParams.y = startY + dy.toInt()
                            try {
                                windowManager.updateViewLayout(this, currentParams)
                            } catch (_: Exception) {
                            }
                        }
                        true
                    }

                    MotionEvent.ACTION_UP -> {
                        mainHandler.removeCallbacks(longPressRunnable)
                        if (!isDragging && !longPressHandled) {
                            onPersonaTapped()
                        }
                        true
                    }

                    MotionEvent.ACTION_CANCEL -> {
                        mainHandler.removeCallbacks(longPressRunnable)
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

    private fun onPersonaTapped() {
        when (conversationState.value) {
            OverlayConversationState.LISTENING -> {
                stopListening()
                conversationState.value = OverlayConversationState.IDLE
            }

            OverlayConversationState.SPEAKING -> {
                ttsManager.stop()
                startVoiceListening()
            }

            OverlayConversationState.THINKING -> {
                // Already thinking — wait for Gemini reply
            }

            OverlayConversationState.IDLE -> {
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
            ttsManager.speak("Please enable microphone access in Mirror Persona so I can hear you.")
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            ttsManager.speak("I am here with you. Voice recognition is unavailable on this device.")
            return
        }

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
                    if (conversationState.value == OverlayConversationState.LISTENING) {
                        conversationState.value = OverlayConversationState.THINKING
                    }
                }

                override fun onError(error: Int) {
                    Log.w(TAG, "Overlay SpeechRecognizer error code=$error")
                    if (conversationState.value == OverlayConversationState.LISTENING ||
                        conversationState.value == OverlayConversationState.THINKING
                    ) {
                        conversationState.value = OverlayConversationState.IDLE
                    }
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    if (spoken.isBlank()) {
                        conversationState.value = OverlayConversationState.IDLE
                    } else {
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
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start voice recognition", e)
            conversationState.value = OverlayConversationState.IDLE
        }
    }

    private fun respondToSpokenInput(spokenText: String) {
        conversationState.value = OverlayConversationState.THINKING
        serviceScope.launch {
            try {
                val reply = personaRepository.sendChatMessageAndReturnReply(spokenText)
                if (reply.isNotBlank()) {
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

    private fun stopListening() {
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
        const val ACTION_STOP_OVERLAY = "com.example.overlay.ACTION_STOP_OVERLAY"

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

        fun stop(context: Context) {
            val intent = Intent(context, PersonaOverlayService::class.java).apply {
                action = ACTION_STOP_OVERLAY
            }
            context.stopService(intent)
        }
    }
}
