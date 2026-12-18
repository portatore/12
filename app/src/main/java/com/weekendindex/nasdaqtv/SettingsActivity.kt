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

        b.inputSymbol.setText(Prefs.symbol(this))
        b.inputSlide.setText(Prefs.slideSec(this).toString())
        b.inputRefresh.setText(Prefs.refreshSec(this).toString())
        b.inputAbove.setText(Prefs.alertAbove(this))
        b.inputBelow.setText(Prefs.alertBelow(this))
        b.inputMode.setText(Prefs.alertMode(this))
        val impulse = Prefs.impulsePct(this)
        b.inputImpulsePct.setText(if (impulse > 0.0) impulse.toString() else "")
        b.inputImpulseMin.setText(Prefs.impulseMin(this).toString())

        b.checkSound.isChecked = Prefs.soundEnabled(this)
        b.checkGradient.isChecked = Prefs.gradientBg(this)
        b.checkSky.isChecked = Prefs.skyBg(this)
        b.checkPriceOnly.isChecked = Prefs.priceOnly(this)
        b.checkNightDim.isChecked = Prefs.nightDim(this)
        when (Prefs.chartHours(this)) {
            3 -> b.rbChart3.isChecked = true
            6 -> b.rbChart6.isChecked = true
            12 -> b.rbChart12.isChecked = true
            else -> b.rbChart24.isChecked = true
        }
        b.checkBreakout.isChecked = Prefs.breakoutAlert(this)

        b.btnTest.setOnClickListener {
            Notifier.createChannels(this)
            Notifier.notifyAlert(this, "Проверка уведомления", "Так будет выглядеть уведомление о цене")
            Notifier.playTone(this, true)
            Toast.makeText(this, "Тестовое уведомление отправлено", Toast.LENGTH_SHORT).show()
        }

        b.btnSave.setOnClickListener {
            Prefs.setSymbol(this, b.inputSymbol.text.toString().ifBlank { "nasdaq" })
            Prefs.setSlideSec(this, b.inputSlide.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: 15)
            Prefs.setRefreshSec(this, b.inputRefresh.text.toString().toIntOrNull()?.coerceAtLeast(2) ?: 5)
            Prefs.setAlertAbove(this, b.inputAbove.text.toString().trim())
            Prefs.setAlertBelow(this, b.inputBelow.text.toString().trim())
            val mode = b.inputMode.text.toString().trim().lowercase().ifBlank { "cross" }
            Prefs.setAlertMode(this, if (mode == "state") "state" else "cross")
            Prefs.setBreakoutAlert(this, b.checkBreakout.isChecked)
            val impulsePct = b.inputImpulsePct.text.toString().trim()
                .replace(',', '.').toDoubleOrNull()?.coerceIn(0.0, 100.0) ?: 0.0
            Prefs.setImpulsePct(this, impulsePct)
            Prefs.setImpulseMin(this, b.inputImpulseMin.text.toString().toIntOrNull()?.coerceIn(1, 240) ?: 15)
            Prefs.setSoundEnabled(this, b.checkSound.isChecked)
            Prefs.setGradientBg(this, b.checkGradient.isChecked)
            Prefs.setSkyBg(this, b.checkSky.isChecked)
            Prefs.setPriceOnly(this, b.checkPriceOnly.isChecked)
            Prefs.setNightDim(this, b.checkNightDim.isChecked)
            val chartHours = when {
                b.rbChart3.isChecked -> 3
                b.rbChart6.isChecked -> 6
                b.rbChart12.isChecked -> 12
                else -> 24
            }
            Prefs.setChartHours(this, chartHours)
            Toast.makeText(this, "Настройки сохранены", Toast.LENGTH_SHORT).show()
            finish()
        }
        b.btnCancel.setOnClickListener { finish() }

        b.inputSymbol.requestFocus()
    }
}
