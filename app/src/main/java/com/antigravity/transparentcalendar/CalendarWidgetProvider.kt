package com.antigravity.transparentcalendar

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.util.Log
import android.widget.RemoteViews
import java.util.Calendar

class CalendarWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        Log.d(TAG, "onUpdate called for ${appWidgetIds.size} widgets")
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
        scheduleMidnightRefresh(context)
        OngoingEventManager.syncOngoingEvent(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action
        if (action == ACTION_MIDNIGHT_REFRESH ||
            action == Intent.ACTION_TIMEZONE_CHANGED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_DATE_CHANGED ||
            action == Intent.ACTION_LOCALE_CHANGED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            Log.d(TAG, "System date/time/refresh broadcast received: $action")
            updateAllWidgets(context)
            scheduleMidnightRefresh(context)
            EventAlarmScheduler.scheduleUpcomingAlarms(context)
            OngoingEventManager.syncOngoingEvent(context)
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        CalendarUpdateJobService.scheduleJob(context)
        scheduleMidnightRefresh(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        for (appWidgetId in appWidgetIds) {
            WidgetPrefs.deleteWidgetPrefs(context, appWidgetId)
        }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        val jobScheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as android.app.job.JobScheduler
        jobScheduler.cancel(1001)
        cancelMidnightRefresh(context)
    }

    companion object {
        private const val TAG = "CalendarWidgetProvider"
        const val ACTION_MIDNIGHT_REFRESH = "com.antigravity.transparentcalendar.ACTION_MIDNIGHT_REFRESH"
        private const val MIDNIGHT_REQUEST_CODE = 9001

        fun updateAllWidgets(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val componentName = ComponentName(context, CalendarWidgetProvider::class.java)
            val appWidgetIds = appWidgetManager.getAppWidgetIds(componentName)
            if (appWidgetIds.isEmpty()) return

            for (appWidgetId in appWidgetIds) {
                updateAppWidget(context, appWidgetManager, appWidgetId)
            }
        }

        fun updateAppWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            Log.d(TAG, "updateAppWidget called for ID: $appWidgetId")
            val views = RemoteViews(context.packageName, R.layout.widget_calendar)

            // Apply opacity to the rounded background ImageView so corners stay smooth at any opacity
            val opacity = WidgetPrefs.getOpacity(context, appWidgetId)
            val alpha = ((opacity * 255) / 100).coerceIn(0, 255)
            views.setInt(R.id.widget_background, "setImageAlpha", alpha)

            // Set up "+" button pending intent to add a calendar event
            try {
                val addEventIntent = Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                }
                val addPendingIntent = PendingIntent.getActivity(
                    context,
                    2000 + appWidgetId,
                    addEventIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.add_button, addPendingIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Error setting add button", e)
            }

            // Set up quick opacity / widget settings button right in the widget header
            try {
                val configIntent = Intent(context, WidgetConfigActivity::class.java).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_CONFIGURE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val configPendingIntent = PendingIntent.getActivity(
                    context,
                    10000 + appWidgetId,
                    configIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.config_button, configPendingIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Error setting config button", e)
            }

            // Set up click on widget date header to open Calendar app at current time
            try {
                val openCalendarIntent = Intent(Intent.ACTION_VIEW).apply {
                    data = Uri.parse("content://com.android.calendar/time/${System.currentTimeMillis()}")
                }
                val openCalendarPendingIntent = PendingIntent.getActivity(
                    context,
                    3000 + appWidgetId,
                    openCalendarIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.date_text, openCalendarPendingIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Error setting calendar open click", e)
            }

            // Set up the collection adapter
            try {
                val intent = Intent(context, CalendarWidgetService::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
                }
                views.setRemoteAdapter(R.id.event_list, intent)
                views.setEmptyView(R.id.event_list, R.id.empty_view)
            } catch (e: Exception) {
                Log.e(TAG, "Error setting adapter", e)
            }

            // Set up item click pending intent template
            try {
                val clickIntentTemplate = Intent(Intent.ACTION_VIEW)
                var flags = PendingIntent.FLAG_UPDATE_CURRENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    flags = flags or PendingIntent.FLAG_MUTABLE
                }
                if (Build.VERSION.SDK_INT >= 34) {
                    // FLAG_ALLOW_UNSAFE_IMPLICIT_INTENT = 16777216
                    flags = flags or 16777216
                }
                val clickPendingIntent = PendingIntent.getActivity(
                    context,
                    4000 + appWidgetId,
                    clickIntentTemplate,
                    flags
                )
                views.setPendingIntentTemplate(R.id.event_list, clickPendingIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Error setting template", e)
            }

            appWidgetManager.updateAppWidget(appWidgetId, views)
            appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.event_list)
            Log.d(TAG, "updateAppWidget finished for ID: $appWidgetId")

            CalendarUpdateJobService.scheduleJob(context)
        }

        /**
         * Schedules a reliable midnight refresh alarm so Pixel (and strict Doze devices)
         * roll over the event list, day headers, and date at 00:00:05 local time every day.
         */
        fun scheduleMidnightRefresh(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val ids = appWidgetManager.getAppWidgetIds(
                ComponentName(context, CalendarWidgetProvider::class.java)
            )
            if (ids.isEmpty()) return

            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, CalendarWidgetProvider::class.java).apply {
                action = ACTION_MIDNIGHT_REFRESH
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                MIDNIGHT_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val nextMidnight = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 5)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

            try {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        nextMidnight,
                        pendingIntent
                    )
                } else {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        nextMidnight,
                        pendingIntent
                    )
                }
                Log.d(TAG, "Scheduled midnight widget refresh for $nextMidnight")
            } catch (e: SecurityException) {
                Log.w(TAG, "Falling back to inexact midnight refresh alarm", e)
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    nextMidnight,
                    pendingIntent
                )
            }
        }

        private fun cancelMidnightRefresh(context: Context) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, CalendarWidgetProvider::class.java).apply {
                action = ACTION_MIDNIGHT_REFRESH
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                MIDNIGHT_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarmManager.cancel(pendingIntent)
        }
    }
}
