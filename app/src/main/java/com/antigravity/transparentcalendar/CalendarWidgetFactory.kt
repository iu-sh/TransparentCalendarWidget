package com.antigravity.transparentcalendar

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.Log
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class CalendarWidgetFactory(private val context: Context, intent: Intent) : RemoteViewsService.RemoteViewsFactory {

    sealed interface WidgetListItem {
        data class EventItem(val event: EventModel, val uniqueId: Long) : WidgetListItem
        data class HeaderItem(val dateText: String, val id: Long) : WidgetListItem
    }

    private var widgetItems: List<WidgetListItem> = ArrayList()
    private val TAG = "CalendarWidgetFactory"

    override fun onCreate() {
        Log.d(TAG, "onCreate")
    }

    override fun onDataSetChanged() {
        Log.d(TAG, "onDataSetChanged")
        val events = fetchEvents()
        widgetItems = processEvents(events)
    }

    override fun onDestroy() {
        Log.d(TAG, "onDestroy")
        widgetItems = emptyList()
    }

    override fun getCount(): Int = widgetItems.size

    override fun getViewAt(position: Int): RemoteViews {
        if (position >= widgetItems.size) {
            return RemoteViews(context.packageName, R.layout.widget_event_item)
        }

        val item = widgetItems[position]
        val now = System.currentTimeMillis()

        return when (item) {
            is WidgetListItem.HeaderItem -> {
                val views = RemoteViews(context.packageName, R.layout.widget_date_header)
                views.setTextViewText(R.id.header_text, item.dateText)
                views
            }
            is WidgetListItem.EventItem -> {
                val event = item.event
                val views = RemoteViews(context.packageName, R.layout.widget_event_item)

                views.setTextViewText(R.id.event_title, event.title)

                val isOngoing = !event.isAllDay && now >= event.start && now < event.end
                val timeText = if (event.isAllDay) {
                    "All Day"
                } else {
                    val timeFormat = DateFormat.getTimeFormat(context)
                    val range = "${timeFormat.format(Date(event.start))} – ${timeFormat.format(Date(event.end))}"
                    if (isOngoing) "● NOW  •  $range" else range
                }
                views.setTextViewText(R.id.event_time, timeText)

                var color = event.color
                if (color == 0) {
                    color = context.getColor(R.color.accent_primary)
                }
                views.setInt(R.id.item_background, "setColorFilter", color)

                val fillInIntent = Intent().apply {
                    val eventUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id)
                    setDataAndType(eventUri, "vnd.android.cursor.item/event")
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.start)
                    putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end)
                }
                views.setOnClickFillInIntent(R.id.item_root, fillInIntent)

                views
            }
        }
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 2

    override fun getItemId(position: Int): Long {
        return when (val item = widgetItems[position]) {
            is WidgetListItem.EventItem -> item.uniqueId
            is WidgetListItem.HeaderItem -> item.id
        }
    }

    override fun hasStableIds(): Boolean = true

    private fun processEvents(events: List<EventModel>): List<WidgetListItem> {
        val items = ArrayList<WidgetListItem>()
        if (events.isEmpty()) return items

        val headerFormat = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
        val now = System.currentTimeMillis()

        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val todayStart = calendar.timeInMillis
        val todayDateText = headerFormat.format(Date(todayStart))

        // All-day events are stored in UTC midnight boundaries
        val utcCalendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))

        for (i in 0..7) {
            val dayStart = calendar.timeInMillis
            val currentDayYear = calendar.get(Calendar.YEAR)
            val currentDayOfYear = calendar.get(Calendar.DAY_OF_YEAR)

            calendar.add(Calendar.DAY_OF_YEAR, 1)
            val dayEnd = calendar.timeInMillis

            val dayDateText = headerFormat.format(Date(dayStart))

            val dayEvents = events.filter { event ->
                if (event.isAllDay) {
                    utcCalendar.timeInMillis = event.start
                    val startVal = utcCalendar.get(Calendar.YEAR) * 400 + utcCalendar.get(Calendar.DAY_OF_YEAR)

                    utcCalendar.timeInMillis = event.end
                    val endVal = utcCalendar.get(Calendar.YEAR) * 400 + utcCalendar.get(Calendar.DAY_OF_YEAR)

                    val loopVal = currentDayYear * 400 + currentDayOfYear
                    loopVal >= startVal && loopVal < endVal
                } else {
                    event.end >= now && event.start < dayEnd && event.end > dayStart
                }
            }

            if (dayEvents.isNotEmpty()) {
                if (dayDateText != todayDateText) {
                    val headerId = ("header_$dayDateText").hashCode().toLong()
                    items.add(WidgetListItem.HeaderItem(dayDateText, headerId))
                }

                for (event in dayEvents) {
                    val uniqueId = "${event.id}_${event.start}_$dayStart".hashCode().toLong()
                    items.add(WidgetListItem.EventItem(event, uniqueId))
                }
            }
        }

        return items
    }

    private fun fetchEvents(): List<EventModel> {
        Log.d(TAG, "fetchEvents called")
        val events = ArrayList<EventModel>()

        if (androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.READ_CALENDAR
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            Log.e(TAG, "READ_CALENDAR permission not granted")
            return events
        }

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.ALL_DAY
        )

        val now = System.currentTimeMillis()
        // Start slightly before today's midnight to ensure UTC all-day events for today are included
        val queryStart = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis - DateUtils.DAY_IN_MILLIS
        val endRange = now + DateUtils.WEEK_IN_MILLIS

        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, queryStart)
        ContentUris.appendId(builder, endRange)

        try {
            val cursor: Cursor? = context.contentResolver.query(
                builder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.ALL_DAY} DESC, ${CalendarContract.Instances.BEGIN} ASC"
            )

            if (cursor == null) {
                Log.e(TAG, "Cursor is null")
                return events
            }

            cursor.use {
                val idIndex = it.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                val titleIndex = it.getColumnIndex(CalendarContract.Instances.TITLE)
                val beginIndex = it.getColumnIndex(CalendarContract.Instances.BEGIN)
                val endIndex = it.getColumnIndex(CalendarContract.Instances.END)
                val colorIndex = it.getColumnIndex(CalendarContract.Instances.DISPLAY_COLOR)
                val allDayIndex = it.getColumnIndex(CalendarContract.Instances.ALL_DAY)

                if (idIndex == -1 || titleIndex == -1 || beginIndex == -1 || endIndex == -1) {
                    Log.e(TAG, "Missing columns in cursor")
                    return events
                }

                while (it.moveToNext()) {
                    val id = it.getLong(idIndex)
                    val title = it.getString(titleIndex) ?: "Untitled Event"
                    val start = it.getLong(beginIndex)
                    val end = it.getLong(endIndex)
                    val color = if (colorIndex != -1) it.getInt(colorIndex) else 0
                    val isAllDay = if (allDayIndex != -1) it.getInt(allDayIndex) == 1 else false

                    events.add(EventModel(id, title, start, end, color, isAllDay))
                }
            }
            Log.d(TAG, "Fetched ${events.size} events")
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching events", e)
        }

        return events
    }
}
