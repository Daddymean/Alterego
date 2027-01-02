package com.example.overlay

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.repository.PersonaRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Schedules and delivers Play-Policy-compliant Morning Intention and Evening Wind-Down
 * voice check-in reminders using inexact daily alarms (zero exact-alarm permission needed).
 */
object CheckInScheduler {
    private const val TAG = "CheckInScheduler"
    const val CHANNEL_ID = "mirror_persona_checkin_channel"
    const val EXTRA_SLOT = "extra_checkin_slot"
    const val SLOT_MORNING = "MORNING"
    const val SLOT_EVENING = "EVENING"

    private const val REQ_MORNING = 6101
    private const val REQ_EVENING = 6102
    private const val NOTIF_ID_MORNING = 6201
    private const val NOTIF_ID_EVENING = 6202

    fun syncSchedules(context: Context, settings: OverlaySettings = OverlayPreferences.ensureLoaded(context)) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return

        if (settings.morningCheckInEnabled) {
            scheduleDailyInexact(
                context = context,
                alarmManager = alarmManager,
                slot = SLOT_MORNING,
                requestCode = REQ_MORNING,
                hour = settings.morningHour,
                minute = settings.morningMinute
            )
        } else {
            cancelSchedule(context, alarmManager, SLOT_MORNING, REQ_MORNING)
        }

        if (settings.eveningCheckInEnabled) {
            scheduleDailyInexact(
                context = context,
                alarmManager = alarmManager,
                slot = SLOT_EVENING,
                requestCode = REQ_EVENING,
                hour = settings.eveningHour,
                minute = settings.eveningMinute
            )
        } else {
            cancelSchedule(context, alarmManager, SLOT_EVENING, REQ_EVENING)
        }
    }

    private fun scheduleDailyInexact(
        context: Context,
        alarmManager: AlarmManager,
        slot: String,
        requestCode: Int,
        hour: Int,
        minute: Int
    ) {
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (before(now)) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        val pending = createReceiverPendingIntent(context, slot, requestCode)
        try {
            alarmManager.setInexactRepeating(
                AlarmManager.RTC_WAKEUP,
                target.timeInMillis,
                AlarmManager.INTERVAL_DAY,
                pending
            )
        } catch (e: Exception) {
            Log.w(TAG, "Unable to schedule $slot check-in: ${e.message}")
        }
    }

    private fun cancelSchedule(
        context: Context,
        alarmManager: AlarmManager,
        slot: String,
        requestCode: Int
    ) {
        val pending = createReceiverPendingIntent(context, slot, requestCode)
        alarmManager.cancel(pending)
    }

    private fun createReceiverPendingIntent(
        context: Context,
        slot: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, CheckInReminderReceiver::class.java).apply {
            action = "com.example.overlay.ACTION_PROACTIVE_CHECKIN_$slot"
            putExtra(EXTRA_SLOT, slot)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Immediately triggers a personalized check-in right now (used by "Test Check-In Now"
     * and by [CheckInReminderReceiver]).
     */
    suspend fun triggerCheckInNow(
        context: Context,
        slot: String,
        allowAutoPopOverlay: Boolean
    ) {
        val repo = PersonaRepository(context.applicationContext)
        val (personaName, prompt) = repo.buildPersonalizedCheckInPrompt(slot)

        postCheckInNotification(
            context = context.applicationContext,
            slot = slot,
            personaName = personaName,
            prompt = prompt
        )

        if (allowAutoPopOverlay && PersonaOverlayService.canDrawOverlays(context)) {
            try {
                PersonaOverlayService.startWithCheckInPrompt(context.applicationContext, prompt)
            } catch (e: Exception) {
                // On Android 12+, background FGS launch may be restricted; notification action still launches it cleanly
                Log.w(TAG, "Deferred overlay pop to notification action: ${e.message}")
            }
        }
    }

    fun postCheckInNotification(
        context: Context,
        slot: String,
        personaName: String,
        prompt: String
    ) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Proactive Voice Check-Ins",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Personalized morning intentions and evening wind-down prompts from your persona."
            }
            nm.createNotificationChannel(channel)
        }

        val isMorning = slot.equals(SLOT_MORNING, ignoreCase = true)
        val notifId = if (isMorning) NOTIF_ID_MORNING else NOTIF_ID_EVENING
        val title = if (isMorning) {
            "Morning Intention • $personaName"
        } else {
            "Evening Wind-Down • $personaName"
        }

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_tab", "journal")
        }
        val openPending = PendingIntent.getActivity(
            context,
            notifId,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(prompt)
            .setStyle(NotificationCompat.BigTextStyle().bigText(prompt))
            .setContentIntent(openPending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)

        if (PersonaOverlayService.canDrawOverlays(context)) {
            val talkIntent = Intent(context, PersonaOverlayService::class.java).apply {
                putExtra(PersonaOverlayService.EXTRA_CHECKIN_PROMPT, prompt)
            }
            val talkPending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    context,
                    notifId + 100,
                    talkIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    context,
                    notifId + 100,
                    talkIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            builder.addAction(0, "Talk Onscreen", talkPending)
        }

        builder.addAction(0, "Reflect", openPending)

        try {
            nm.notify(notifId, builder.build())
        } catch (e: SecurityException) {
            Log.w(TAG, "POST_NOTIFICATIONS not granted yet: ${e.message}")
        }
    }
}

class CheckInReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        com.example.util.FirebaseBootstrap.ensureInitializedIfCloudMode(context)
        val slot = intent.getStringExtra(CheckInScheduler.EXTRA_SLOT) ?: CheckInScheduler.SLOT_MORNING
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = OverlayPreferences.ensureLoaded(context)
                CheckInScheduler.triggerCheckInNow(
                    context = context,
                    slot = slot,
                    allowAutoPopOverlay = settings.autoPopOverlayOnCheckIn
                )
            } finally {
                pendingResult.finish()
            }
        }
    }
}
