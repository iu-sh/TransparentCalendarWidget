package com.antigravity.transparentcalendar

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context

object WidgetPrefs {
    private const val PREFS_NAME = "com.antigravity.transparentcalendar.prefs"
    private const val KEY_DEFAULT_OPACITY = "default_opacity"
    const val DEFAULT_OPACITY = 50

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getOpacity(context: Context, appWidgetId: Int): Int {
        val p = prefs(context)
        val fallback = p.getInt(KEY_DEFAULT_OPACITY, DEFAULT_OPACITY)
        return p.getInt("opacity_$appWidgetId", fallback).coerceIn(0, 100)
    }

    fun setOpacity(context: Context, appWidgetId: Int, opacity: Int) {
        val clamped = opacity.coerceIn(0, 100)
        prefs(context).edit()
            .putInt("opacity_$appWidgetId", clamped)
            .putInt(KEY_DEFAULT_OPACITY, clamped)
            .apply()
    }

    fun getDefaultOpacity(context: Context): Int {
        val p = prefs(context)
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val ids = appWidgetManager.getAppWidgetIds(
            ComponentName(context, CalendarWidgetProvider::class.java)
        )
        if (ids.isNotEmpty()) {
            return getOpacity(context, ids.first())
        }
        return p.getInt(KEY_DEFAULT_OPACITY, DEFAULT_OPACITY).coerceIn(0, 100)
    }

    fun setOpacityForAllWidgets(context: Context, opacity: Int) {
        val clamped = opacity.coerceIn(0, 100)
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val ids = appWidgetManager.getAppWidgetIds(
            ComponentName(context, CalendarWidgetProvider::class.java)
        )
        val editor = prefs(context).edit().putInt(KEY_DEFAULT_OPACITY, clamped)
        for (id in ids) {
            editor.putInt("opacity_$id", clamped)
        }
        editor.apply()
        CalendarWidgetProvider.updateAllWidgets(context)
    }

    fun deleteWidgetPrefs(context: Context, appWidgetId: Int) {
        prefs(context).edit().remove("opacity_$appWidgetId").apply()
    }
}
