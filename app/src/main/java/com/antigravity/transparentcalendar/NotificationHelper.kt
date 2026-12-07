package com.antigravity.transparentcalendar

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import android.util.Log
import androidx.core.app.NotificationCompat
import java.util.Date

object NotificationHelper {
    private const val TAG = "NotificationHelper"
    private const val CHANNEL_ID = "calendar_events"
    private const val CHANNEL_NAME = "Calendar Event Reminders"

    fun showEventNotification(
        context: Context,
        eventId: Long,
        title: String,
        startTime: Long,
        endTime: Long
    ) {
        Log.d(TAG, "Showing notification for: $title")

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val settingsPrefs = context.getSharedPreferences("notification_settings", Context.MODE_PRIVATE)
        val vibrationEnabled = settingsPrefs.getBoolean("vibration_enabled", true)

        ensureNotificationChannel(notificationManager, vibrationEnabled)

        val fullscreenIntent = Intent(context, NotificationActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("event_id", eventId)
            putExtra("event_title", title)
            putExtra("event_start", startTime)
            putExtra("event_end", endTime)
            putExtra("notification_id", eventId.toInt())
        }

        val fullscreenPendingIntent = PendingIntent.getActivity(
            context,
            eventId.toInt(),
            fullscreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val timeFormat = DateFormat.getTimeFormat(context)
        val contentText = if (startTime > 0 && endTime > startTime) {
            "Starting now  •  ${timeFormat.format(Date(startTime))} – ${timeFormat.format(Date(endTime))}"
        } else {
            context.getString(R.string.notification_starting_now)
        }

        // Build notification - dismissible so it works well with WearOS
        // Sound and vibration are handled by AlarmReceiver directly for reliability
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_calendar)
            .setContentTitle(title)
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setOngoing(false)
            .setFullScreenIntent(fullscreenPendingIntent, true)
            .setContentIntent(fullscreenPendingIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setLocalOnly(false)

        val notification = builder.build()

        try {
            notificationManager.notify(eventId.toInt(), notification)
            Log.d(TAG, "Notification posted with ID: ${eventId.toInt()}")
        } catch (e: SecurityException) {
            Log.e(TAG, "Cannot post notification - permission denied", e)
        }
    }

    fun cancelNotification(context: Context, notificationId: Int) {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(notificationId)
        Log.d(TAG, "Cancelled notification: $notificationId")
    }

    private fun ensureNotificationChannel(
        notificationManager: NotificationManager,
        vibrationEnabled: Boolean
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (notificationManager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Alerts when a calendar event starts"
                    enableVibration(vibrationEnabled)
                    if (vibrationEnabled) {
                        vibrationPattern = longArrayOf(0, 500, 200, 500)
                    }
                    lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
                }
                notificationManager.createNotificationChannel(channel)
            }
        }
    }
}
