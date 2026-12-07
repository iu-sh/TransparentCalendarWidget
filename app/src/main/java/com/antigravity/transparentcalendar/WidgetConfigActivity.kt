package com.antigravity.transparentcalendar

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class WidgetConfigActivity : AppCompatActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private val TAG = "WidgetConfigActivity"

    private lateinit var previewBg: ImageView
    private lateinit var opacityValueText: TextView
    private lateinit var opacitySlider: Slider
    private lateinit var presetViews: List<Pair<Int, TextView>>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            setContentView(R.layout.activity_widget_config)

            appWidgetId = intent?.extras?.getInt(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID
            ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

            if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
                Log.e(TAG, "Invalid Widget ID, finishing")
                Toast.makeText(this, "Invalid Widget ID", Toast.LENGTH_SHORT).show()
                finish()
                return
            }

            setResult(Activity.RESULT_CANCELED)

            previewBg = findViewById(R.id.preview_widget_bg)
            opacityValueText = findViewById(R.id.opacity_value_text)
            opacitySlider = findViewById(R.id.opacity_slider)

            val dateText = findViewById<TextView>(R.id.preview_date_text)
            dateText.text = SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date())

            presetViews = listOf(
                0 to findViewById(R.id.preset_0),
                25 to findViewById(R.id.preset_25),
                50 to findViewById(R.id.preset_50),
                75 to findViewById(R.id.preset_75),
                100 to findViewById(R.id.preset_100)
            )

            val initialOpacity = WidgetPrefs.getOpacity(this, appWidgetId)
            applyOpacityToUi(initialOpacity)

            opacitySlider.addOnChangeListener { _, value, _ ->
                applyOpacityToUi(value.toInt())
            }

            findViewById<TextView>(R.id.btn_opacity_minus).setOnClickListener {
                val next = (opacitySlider.value.toInt() - 5).coerceIn(0, 100)
                applyOpacityToUi(next)
            }

            findViewById<TextView>(R.id.btn_opacity_plus).setOnClickListener {
                val next = (opacitySlider.value.toInt() + 5).coerceIn(0, 100)
                applyOpacityToUi(next)
            }

            for ((presetValue, view) in presetViews) {
                view.setOnClickListener {
                    applyOpacityToUi(presetValue)
                }
            }

            findViewById<MaterialButton>(R.id.save_button).setOnClickListener {
                try {
                    val opacity = opacitySlider.value.toInt()
                    WidgetPrefs.setOpacity(this, appWidgetId, opacity)

                    val appWidgetManager = AppWidgetManager.getInstance(this)
                    CalendarWidgetProvider.updateAppWidget(this, appWidgetManager, appWidgetId)

                    val resultValue = Intent().apply {
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    }
                    setResult(Activity.RESULT_OK, resultValue)
                    finish()
                } catch (e: Exception) {
                    Log.e(TAG, "Error saving widget config", e)
                    Toast.makeText(this, "Error saving: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in onCreate", e)
            Toast.makeText(this, "Error starting config: ${e.message}", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun applyOpacityToUi(opacity: Int) {
        val clamped = opacity.coerceIn(0, 100)
        if (opacitySlider.value.toInt() != clamped) {
            opacitySlider.value = clamped.toFloat()
        }
        opacityValueText.text = "$clamped%"
        previewBg.imageAlpha = ((clamped * 255) / 100).coerceIn(0, 255)

        for ((presetValue, view) in presetViews) {
            val selected = presetValue == clamped
            view.setBackgroundResource(if (selected) R.drawable.chip_bg_selected else R.drawable.chip_bg)
            view.setTextColor(getColor(if (selected) R.color.text_primary else R.color.text_secondary))
        }
    }
}
