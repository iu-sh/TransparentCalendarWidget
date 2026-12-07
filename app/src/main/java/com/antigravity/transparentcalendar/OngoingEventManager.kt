package com.antigravity.transparentcalendar

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.Date

object OngoingEventManager {

    private const val TAG = "OngoingEventManager"
    private const val LIVE_CHANNEL_ID = "live_ongoing_event"
    private const val LIVE_CHANNEL_NAME = "Live Ongoing Event"
    private const val LIVE_NOTIFICATION_ID = 777001
    private const val TICK_REQUEST_CODE = 777002
    private const val DISMISS_REQUEST_CODE = 777003
    private const val OPEN_EVENT_REQUEST_CODE = 777004

    private const val PREFS_NAME = "notification_settings"
    const val KEY_LIVE_ONGOING_ENABLED = "live_ongoing_enabled"
    private const val KEY_DISMISSED_INSTANCE = "dismissed_live_instance"

    const val ACTION_TICK_LIVE_EVENT = "com.antigravity.transparentcalendar.ACTION_TICK_LIVE_EVENT"
    const val ACTION_DISMISS_LIVE_EVENT = "com.antigravity.transparentcalendar.ACTION_DISMISS_LIVE_EVENT"
    const val EXTRA_INSTANCE_KEY = "instance_key"

    fun isEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_LIVE_ONGOING_ENABLED, true)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_LIVE_ONGOING_ENABLED, enabled)
            .apply()
        if (enabled) {
            syncOngoingEvent(context)
        } else {
            clearLiveNotification(context)
        }
    }

    fun getCurrentOngoingEvent(context: Context): EventModel? {
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CALENDAR)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }

        val now = System.currentTimeMillis()
        val queryStart = now - DateUtils.DAY_IN_MILLIS
        val queryEnd = now + DateUtils.DAY_IN_MILLIS

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.ALL_DAY
        )

        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, queryStart)
        ContentUris.appendId(builder, queryEnd)

        val ongoingEvents = mutableListOf<EventModel>()
        try {
            context.contentResolver.query(
                builder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                val titleIdx = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val beginIdx = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val endIdx = cursor.getColumnIndex(CalendarContract.Instances.END)
                val colorIdx = cursor.getColumnIndex(CalendarContract.Instances.DISPLAY_COLOR)
                val allDayIdx = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)

                if (idIdx == -1 || titleIdx == -1 || beginIdx == -1 || endIdx == -1) return null

                while (cursor.moveToNext()) {
                    val isAllDay = if (allDayIdx != -1) cursor.getInt(allDayIdx) == 1 else false
                    if (isAllDay) continue

                    val start = cursor.getLong(beginIdx)
                    val end = cursor.getLong(endIdx)
                    if (now >= start && now < end) {
                        ongoingEvents.add(
                            EventModel(
                                id = cursor.getLong(idIdx),
                                title = cursor.getString(titleIdx) ?: "Ongoing Event",
                                start = start,
                                end = end,
                                color = if (colorIdx != -1) cursor.getInt(colorIdx) else 0,
                                isAllDay = false
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error querying ongoing events", e)
        }

        // Prefer the most recently started ongoing event
        return ongoingEvents.maxByOrNull { it.start }
    }

    fun syncOngoingEvent(context: Context) {
        if (!isEnabled(context)) {
            clearLiveNotification(context)
            return
        }

        val ongoing = getCurrentOngoingEvent(context)
        if (ongoing == null) {
            clearLiveNotification(context)
            return
        }

        val instanceKey = "${ongoing.id}_${ongoing.start}"
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_DISMISSED_INSTANCE, null) == instanceKey) {
            // User dismissed this instance; cancel notification but check again right when it ends
            cancelNotificationOnly(context)
            scheduleNextTick(context, ongoing.end + 1000L)
            return
        }

        showLiveNotification(context, ongoing, instanceKey)

        // Schedule next update in 60 seconds, or right when the event ends (whichever is sooner)
        val now = System.currentTimeMillis()
        val nextMinuteTick = now + 60_000L
        val nextUpdateAt = minOf(nextMinuteTick, ongoing.end + 1000L)
        scheduleNextTick(context, nextUpdateAt)
    }

    fun dismissEventInstance(context: Context, instanceKey: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISMISSED_INSTANCE, instanceKey)
            .apply()
        cancelNotificationOnly(context)
        Log.d(TAG, "Dismissed live notification for instance: $instanceKey")
    }

    fun clearLiveNotification(context: Context) {
        cancelNotificationOnly(context)
        cancelTickAlarm(context)
    }

    private fun cancelNotificationOnly(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(LIVE_NOTIFICATION_ID)
    }

    private fun showLiveNotification(context: Context, event: EventModel, instanceKey: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureLiveChannel(nm)

        val now = System.currentTimeMillis()
        val elapsedMs = (now - event.start).coerceAtLeast(0L)
        val elapsedMin = (elapsedMs / 60_000L).toInt()
        val remainingMs = (event.end - now).coerceAtLeast(0L)
        val remainingMin = ((remainingMs + 59_999L) / 60_000L).toInt()
        val totalMs = (event.end - event.start).coerceAtLeast(1L)
        val progress = ((elapsedMs * 100L) / totalMs).toInt().coerceIn(0, 100)

        val endFormatted = DateFormat.getTimeFormat(context).format(Date(event.end))
        val contentText = "${formatDuration(elapsedMin)} elapsed  •  ${formatDuration(remainingMin)} left  •  Ends $endFormatted"
        val shortChipText = formatShortChip(elapsedMin)

        // Tap notification to open the event in Calendar app
        val openEventIntent = Intent(Intent.ACTION_VIEW).apply {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id)
            setDataAndType(uri, "vnd.android.cursor.item/event")
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.start)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            OPEN_EVENT_REQUEST_CODE,
            openEventIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Dismiss action button
        val dismissIntent = Intent(context, OngoingEventReceiver::class.java).apply {
            action = ACTION_DISMISS_LIVE_EVENT
            putExtra(EXTRA_INSTANCE_KEY, instanceKey)
        }
        val dismissPendingIntent = PendingIntent.getBroadcast(
            context,
            DISMISS_REQUEST_CODE,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Android 16+ Live Update promotion extras (safe & ignored on older Android versions)
        val liveExtras = Bundle().apply {
            putBoolean("android.requestPromotedOngoing", true)
            putCharSequence("android.shortCriticalText", shortChipText)
        }

        val notification = NotificationCompat.Builder(context, LIVE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_calendar_live)
            .setContentTitle(event.title)
            .setContentText(contentText)
            .setSubText("Live event")
            .setOngoing(true)
            .setUsesChronometer(true)
            .setWhen(event.start)
            .setShowWhen(true)
            .setProgress(100, progress, false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setColorized(false)
            .setGroupSummary(false)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPendingIntent)
            .addAction(0, "Dismiss", dismissPendingIntent)
            .addExtras(liveExtras)
            .build()

        try {
            nm.notify(LIVE_NOTIFICATION_ID, notification)
            Log.d(TAG, "Updated live notification: ${event.title} ($shortChipText, $progress%)")
        } catch (e: SecurityException) {
            Log.e(TAG, "Cannot post live notification - permission denied", e)
        }
    }

    private fun ensureLiveChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (nm.getNotificationChannel(LIVE_CHANNEL_ID) == null) {
                // IMPORTANCE_DEFAULT (with no sound/vibration) is required so Android 16 can promote to Live Updates
                val channel = NotificationChannel(
                    LIVE_CHANNEL_ID,
                    LIVE_CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Shows elapsed time and progress for your currently ongoing calendar event"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                    lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun scheduleNextTick(context: Context, triggerAtMillis: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, OngoingEventReceiver::class.java).apply {
            action = ACTION_TICK_LIVE_EVENT
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            TICK_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            }
        } catch (e: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
        }
    }

    private fun cancelTickAlarm(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, OngoingEventReceiver::class.java).apply {
            action = ACTION_TICK_LIVE_EVENT
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            TICK_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pendingIntent)
    }

    fun formatDuration(minutes: Int): String {
        return when {
            minutes < 1 -> "<1m"
            minutes < 60 -> "${minutes}m"
            minutes % 60 == 0 -> "${minutes / 60}h"
            else -> "${minutes / 60}h ${minutes % 60}m"
        }
    }

    private fun formatShortChip(elapsedMinutes: Int): String {
        return when {
            elapsedMinutes < 60 -> "${elapsedMinutes}m"
            elapsedMinutes % 60 == 0 -> "${elapsedMinutes / 60}h"
            else -> "${elapsedMinutes / 60}h${elapsedMinutes % 60}m"
        }
    }
}
