package com.weekendindex.nasdaqtv

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.weekendindex.nasdaqtv.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {
    private lateinit var b: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.inputSymbols.setText(Prefs.symbols(this).joinToString(","))
        b.inputRotate.setText(Prefs.rotateSec(this).toString())
        b.inputRefresh.setText(Prefs.refreshSec(this).toString())
        b.inputAbove.setText(Prefs.alertAbove(this))
        b.inputBelow.setText(Prefs.alertBelow(this))
        b.inputMode.setText(Prefs.alertMode(this))
        b.inputDrift.setText(Prefs.driftPx(this).toString())
        b.checkSound.isChecked = Prefs.soundEnabled(this)

        b.btnSave.setOnClickListener {
            Prefs.setSymbols(this, b.inputSymbols.text.toString().ifBlank { "nasdaq" })
            Prefs.setRotateSec(this, b.inputRotate.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: 20)
            Prefs.setRefreshSec(this, b.inputRefresh.text.toString().toIntOrNull()?.coerceAtLeast(2) ?: 5)
            Prefs.setAlertAbove(this, b.inputAbove.text.toString().trim())
            Prefs.setAlertBelow(this, b.inputBelow.text.toString().trim())
            val mode = b.inputMode.text.toString().trim().lowercase().ifBlank { "cross" }
            Prefs.setAlertMode(this, if (mode == "state") "state" else "cross")
            Prefs.setDriftPx(this, b.inputDrift.text.toString().toIntOrNull()?.coerceIn(0, 80) ?: 18)
            Prefs.setSoundEnabled(this, b.checkSound.isChecked)
            Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show()
            finish()
        }
        b.btnCancel.setOnClickListener { finish() }
    }
}
