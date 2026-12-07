package com.antigravity.transparentcalendar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class OngoingEventReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "OngoingEventReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            OngoingEventManager.ACTION_TICK_LIVE_EVENT -> {
                Log.d(TAG, "Live event tick received")
                OngoingEventManager.syncOngoingEvent(context)
                // If the event just ended, also refresh widgets so the NOW badge clears
                if (OngoingEventManager.getCurrentOngoingEvent(context) == null) {
                    CalendarWidgetProvider.updateAllWidgets(context)
                }
            }
            OngoingEventManager.ACTION_DISMISS_LIVE_EVENT -> {
                val instanceKey = intent.getStringExtra(OngoingEventManager.EXTRA_INSTANCE_KEY)
                if (!instanceKey.isNullOrEmpty()) {
                    OngoingEventManager.dismissEventInstance(context, instanceKey)
                } else {
                    OngoingEventManager.clearLiveNotification(context)
                }
            }
        }
    }
}
