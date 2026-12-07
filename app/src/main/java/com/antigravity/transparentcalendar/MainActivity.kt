package com.antigravity.transparentcalendar

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.slider.Slider
import com.google.android.material.switchmaterial.SwitchMaterial
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var switchLiveOngoing: SwitchMaterial
    private lateinit var switchNotifications: SwitchMaterial
    private lateinit var switchSound: SwitchMaterial
    private lateinit var switchVibration: SwitchMaterial
    private lateinit var soundPickerRow: LinearLayout
    private lateinit var soundNameText: TextView
    private lateinit var alarmsRecyclerView: RecyclerView
    private lateinit var emptyAlarmsText: TextView
    private lateinit var alarmsCountBadge: TextView

    // Live ongoing card views
    private lateinit var liveEventCard: LinearLayout
    private lateinit var liveEventTitle: TextView
    private lateinit var liveEventMeta: TextView
    private lateinit var liveEventProgress: ProgressBar

    // Widget opacity controls
    private lateinit var mainOpacitySlider: Slider
    private lateinit var mainOpacityValue: TextView
    private lateinit var mainPreviewBg: ImageView
    private lateinit var mainPreviewDate: TextView
    private lateinit var mainPresetViews: List<Pair<Int, TextView>>

    private lateinit var alarmAdapter: ScheduledAlarmAdapter
    private val settingsPrefs by lazy { getSharedPreferences("notification_settings", Context.MODE_PRIVATE) }

    private val requestCalendarPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            val readGranted = permissions[Manifest.permission.READ_CALENDAR] ?: false
            if (readGranted) {
                requestNotificationPermission()
            } else {
                Toast.makeText(this, "Calendar permission denied.", Toast.LENGTH_LONG).show()
            }
        }

    private val requestNotificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            checkExactAlarmPermission()
        }

    private val soundPickerLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                @Suppress("DEPRECATION")
                val uri = result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
                if (uri != null) {
                    settingsPrefs.edit().putString("notification_sound_uri", uri.toString()).apply()
                    updateSoundName(uri)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        loadSettings()
        setupListeners()
        checkAndRequestPermissions()
    }

    override fun onResume() {
        super.onResume()
        mainPreviewDate.text = SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date())
        applyOpacityToMainUi(WidgetPrefs.getDefaultOpacity(this), commitToWidgets = false)
        loadScheduledAlarms()
        updateLiveEventCard()
        CalendarWidgetProvider.updateAllWidgets(this)
        CalendarWidgetProvider.scheduleMidnightRefresh(this)
        OngoingEventManager.syncOngoingEvent(this)
    }

    private fun initViews() {
        switchLiveOngoing = findViewById(R.id.switch_live_ongoing)
        switchNotifications = findViewById(R.id.switch_notifications)
        switchSound = findViewById(R.id.switch_sound)
        switchVibration = findViewById(R.id.switch_vibration)
        soundPickerRow = findViewById(R.id.sound_picker_row)
        soundNameText = findViewById(R.id.sound_name)
        alarmsRecyclerView = findViewById(R.id.alarms_list)
        emptyAlarmsText = findViewById(R.id.empty_alarms)
        alarmsCountBadge = findViewById(R.id.alarms_count_badge)

        liveEventCard = findViewById(R.id.live_event_card)
        liveEventTitle = findViewById(R.id.live_event_title)
        liveEventMeta = findViewById(R.id.live_event_meta)
        liveEventProgress = findViewById(R.id.live_event_progress)

        mainOpacitySlider = findViewById(R.id.main_opacity_slider)
        mainOpacityValue = findViewById(R.id.main_opacity_value)
        mainPreviewBg = findViewById(R.id.main_preview_bg)
        mainPreviewDate = findViewById(R.id.main_preview_date)

        mainPresetViews = listOf(
            0 to findViewById(R.id.main_preset_0),
            25 to findViewById(R.id.main_preset_25),
            50 to findViewById(R.id.main_preset_50),
            75 to findViewById(R.id.main_preset_75),
            100 to findViewById(R.id.main_preset_100)
        )

        alarmAdapter = ScheduledAlarmAdapter { alarm ->
            dismissAlarm(alarm)
        }
        alarmsRecyclerView.layoutManager = LinearLayoutManager(this)
        alarmsRecyclerView.adapter = alarmAdapter
    }

    private fun loadSettings() {
        switchLiveOngoing.isChecked = OngoingEventManager.isEnabled(this)
        switchNotifications.isChecked = settingsPrefs.getBoolean("notifications_enabled", true)
        switchSound.isChecked = settingsPrefs.getBoolean("sound_enabled", true)
        switchVibration.isChecked = settingsPrefs.getBoolean("vibration_enabled", true)

        val soundUri = settingsPrefs.getString("notification_sound_uri", null)
        if (soundUri != null) {
            updateSoundName(Uri.parse(soundUri))
        } else {
            soundNameText.text = "Default"
        }

        updateSettingsEnabled()
        applyOpacityToMainUi(WidgetPrefs.getDefaultOpacity(this), commitToWidgets = false)
    }

    private fun setupListeners() {
        findViewById<TextView>(R.id.btn_refresh_widget).setOnClickListener {
            scheduleAlarmsAndJob()
            CalendarWidgetProvider.updateAllWidgets(this)
            OngoingEventManager.syncOngoingEvent(this)
            updateLiveEventCard()
            Toast.makeText(this, "Widget & events synced", Toast.LENGTH_SHORT).show()
        }

        mainOpacitySlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                applyOpacityToMainUi(value.toInt(), commitToWidgets = false)
            }
        }
        mainOpacitySlider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}
            override fun onStopTrackingTouch(slider: Slider) {
                WidgetPrefs.setOpacityForAllWidgets(this@MainActivity, slider.value.toInt())
            }
        })

        findViewById<TextView>(R.id.main_btn_opacity_minus).setOnClickListener {
            val next = (mainOpacitySlider.value.toInt() - 5).coerceIn(0, 100)
            applyOpacityToMainUi(next, commitToWidgets = true)
        }

        findViewById<TextView>(R.id.main_btn_opacity_plus).setOnClickListener {
            val next = (mainOpacitySlider.value.toInt() + 5).coerceIn(0, 100)
            applyOpacityToMainUi(next, commitToWidgets = true)
        }

        for ((presetValue, view) in mainPresetViews) {
            view.setOnClickListener {
                applyOpacityToMainUi(presetValue, commitToWidgets = true)
            }
        }

        switchLiveOngoing.setOnCheckedChangeListener { _, isChecked ->
            OngoingEventManager.setEnabled(this, isChecked)
            updateLiveEventCard()
        }

        switchNotifications.setOnCheckedChangeListener { _, isChecked ->
            settingsPrefs.edit().putBoolean("notifications_enabled", isChecked).apply()
            updateSettingsEnabled()
            if (isChecked) {
                EventAlarmScheduler.scheduleUpcomingAlarms(this)
                loadScheduledAlarms()
            }
        }

        switchSound.setOnCheckedChangeListener { _, isChecked ->
            settingsPrefs.edit().putBoolean("sound_enabled", isChecked).apply()
        }

        switchVibration.setOnCheckedChangeListener { _, isChecked ->
            settingsPrefs.edit().putBoolean("vibration_enabled", isChecked).apply()
        }

        soundPickerRow.setOnClickListener {
            openSoundPicker()
        }
    }

    private fun applyOpacityToMainUi(opacity: Int, commitToWidgets: Boolean) {
        val clamped = opacity.coerceIn(0, 100)
        if (mainOpacitySlider.value.toInt() != clamped) {
            mainOpacitySlider.value = clamped.toFloat()
        }
        mainOpacityValue.text = "$clamped%"
        mainPreviewBg.imageAlpha = ((clamped * 255) / 100).coerceIn(0, 255)

        for ((presetValue, view) in mainPresetViews) {
            val selected = presetValue == clamped
            view.setBackgroundResource(if (selected) R.drawable.chip_bg_selected else R.drawable.chip_bg)
            view.setTextColor(getColor(if (selected) R.color.text_primary else R.color.text_secondary))
        }

        if (commitToWidgets) {
            WidgetPrefs.setOpacityForAllWidgets(this, clamped)
        }
    }

    private fun updateLiveEventCard() {
        val ongoing = OngoingEventManager.getCurrentOngoingEvent(this)
        if (ongoing == null) {
            liveEventCard.visibility = View.GONE
            return
        }

        val now = System.currentTimeMillis()
        val elapsedMin = ((now - ongoing.start).coerceAtLeast(0L) / 60_000L).toInt()
        val remainingMin = (((ongoing.end - now).coerceAtLeast(0L) + 59_999L) / 60_000L).toInt()
        val totalMs = (ongoing.end - ongoing.start).coerceAtLeast(1L)
        val progress = (((now - ongoing.start).coerceAtLeast(0L) * 100L) / totalMs).toInt().coerceIn(0, 100)
        val endFormatted = DateFormat.getTimeFormat(this).format(Date(ongoing.end))

        liveEventCard.visibility = View.VISIBLE
        liveEventTitle.text = ongoing.title
        liveEventMeta.text = "${OngoingEventManager.formatDuration(elapsedMin)} elapsed  •  ${OngoingEventManager.formatDuration(remainingMin)} left  •  Ends $endFormatted"
        liveEventProgress.progress = progress
    }

    private fun updateSettingsEnabled() {
        val enabled = switchNotifications.isChecked
        switchSound.isEnabled = enabled
        switchVibration.isEnabled = enabled
        soundPickerRow.isEnabled = enabled
        soundPickerRow.alpha = if (enabled) 1.0f else 0.45f
    }

    private fun openSoundPicker() {
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Select Notification Sound")
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)

            val existingUri = settingsPrefs.getString("notification_sound_uri", null)
            if (existingUri != null) {
                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(existingUri))
            }
        }
        soundPickerLauncher.launch(intent)
    }

    private fun updateSoundName(uri: Uri) {
        val ringtone = RingtoneManager.getRingtone(this, uri)
        soundNameText.text = ringtone?.getTitle(this) ?: "Custom"
    }

    private fun loadScheduledAlarms() {
        val alarms = EventAlarmScheduler.getScheduledAlarms(this)
        alarmAdapter.updateAlarms(alarms)
        alarmsCountBadge.text = alarms.size.toString()

        if (alarms.isEmpty()) {
            emptyAlarmsText.visibility = View.VISIBLE
            alarmsRecyclerView.visibility = View.GONE
        } else {
            emptyAlarmsText.visibility = View.GONE
            alarmsRecyclerView.visibility = View.VISIBLE
        }
    }

    private fun dismissAlarm(alarm: ScheduledAlarm) {
        EventAlarmScheduler.cancelAlarmByUniqueId(this, alarm.uniqueId)
        Toast.makeText(this, "Reminder dismissed", Toast.LENGTH_SHORT).show()
        loadScheduledAlarms()
    }

    private fun checkAndRequestPermissions() {
        val readCalendar = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALENDAR)
        val writeCalendar = ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CALENDAR)

        if (readCalendar != PackageManager.PERMISSION_GRANTED ||
            writeCalendar != PackageManager.PERMISSION_GRANTED
        ) {
            requestCalendarPermissionsLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_CALENDAR,
                    Manifest.permission.WRITE_CALENDAR
                )
            )
        } else {
            requestNotificationPermission()
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        checkExactAlarmPermission()
    }

    private fun checkExactAlarmPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!alarmManager.canScheduleExactAlarms()) {
                Toast.makeText(this, "Please allow exact alarms for event notifications", Toast.LENGTH_LONG).show()
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
                return
            }
        }

        scheduleAlarmsAndJob()
    }

    private fun scheduleAlarmsAndJob() {
        CalendarUpdateJobService.scheduleJob(this)
        EventAlarmScheduler.scheduleUpcomingAlarms(this)
        CalendarWidgetProvider.scheduleMidnightRefresh(this)
        OngoingEventManager.syncOngoingEvent(this)
        loadScheduledAlarms()
        updateLiveEventCard()
    }
}
