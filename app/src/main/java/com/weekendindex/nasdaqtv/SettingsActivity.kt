package com.weekendindex.nasdaqtv

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.weekendindex.nasdaqtv.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {
    private lateinit var b: ActivitySettingsBinding
    private var testVariant = 0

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
        b.checkBgMode.isChecked = Prefs.bgMode(this)

        b.btnTest.setOnClickListener {
            Notifier.createChannels(this)
            Notifier.notifyAlert(this, "Проверка уведомления", "Так будет выглядеть уведомление о цене")
            Notifier.playTone(this, true)
            if (AlertOverlay.canDraw(this)) {
                // Демонстрация всплывающей плашки (в фоне такие же появляются поверх фильмов):
                // каждое нажатие показывает следующий вариант — максимум, минимум, установленная цена.
                val demo = when (testVariant % 3) {
                    0 -> AlertEngine.Event(
                        up = true,
                        text = "Пробитие максимума цены за день",
                        kind = AlertEngine.Kind.DAY_HIGH,
                        price = 27955.5,
                        level = 27949.0
                    )
                    1 -> AlertEngine.Event(
                        up = false,
                        text = "Пробитие минимума цены за день",
                        kind = AlertEngine.Kind.DAY_LOW,
                        price = 27120.0,
                        level = 27153.0
                    )
                    else -> AlertEngine.Event(
                        up = true,
                        text = "Пробитие установленной цены ${AlertEngine.fmt(27950.0)}",
                        kind = AlertEngine.Kind.LEVEL_ABOVE,
                        price = 27955.5,
                        level = 27950.0
                    )
                }
                testVariant++
                AlertOverlay.show(this, "Nasdaq 100", listOf(demo))
                Toast.makeText(this, "Тестовое уведомление отправлено", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Для плашки включите «Поверх других приложений»", Toast.LENGTH_LONG).show()
                AlertOverlay.openSettings(this)
            }
        }
        b.btnOverlayPerm.setOnClickListener { AlertOverlay.openSettings(this) }

        // Полное выключение приложения на телевизоре: останавливаем сервис, уведомления, плашки
        // и закрываем приложение с возвратом на главный экран ТВ. Повторный запуск с ТВ включит его снова.
        b.btnPowerOff.setOnClickListener {
            Prefs.setAppEnabled(this, false)
            stopAlertService()
            AlertOverlay.clear(this)
            try {
                NotificationManagerCompat.from(this).cancelAll()
            } catch (_: Exception) {
            }
            Toast.makeText(
                applicationContext,
                "Приложение выключено на телевизоре. Оповещения не работают. Запустите приложение с главного экрана ТВ, чтобы включить снова.",
                Toast.LENGTH_LONG
            ).show()
            finishAndRemoveTask()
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

            // Фоновый режим (только оповещения): включение/выключение фонового мониторинга
            val bgWas = Prefs.bgMode(this)
            val bgNow = b.checkBgMode.isChecked
            Prefs.setBgMode(this, bgNow)
            if (bgNow) {
                startAlertService()
            } else {
                stopAlertService()
                AlertOverlay.clear(this)
            }
            val msg = when {
                bgNow && !bgWas -> "Фоновый режим включён: оповещения приходят, даже когда панель закрыта"
                !bgNow && bgWas -> "Фоновый режим выключен: оповещения только при открытой панели"
                else -> "Настройки сохранены"
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            finish()
        }
        b.btnCancel.setOnClickListener { finish() }

        b.inputSymbol.requestFocus()
    }

    private fun startAlertService() {
        try {
            ContextCompat.startForegroundService(this, Intent(this, AlertService::class.java))
        } catch (_: Exception) {
        }
    }

    private fun stopAlertService() {
        try {
            stopService(Intent(this, AlertService::class.java))
        } catch (_: Exception) {
        }
    }

    override fun onResume() {
        super.onResume()
        updateOverlayStatus()
    }

    private fun updateOverlayStatus() {
        val ok = AlertOverlay.canDraw(this)
        b.overlayStatus.text = if (ok) {
            "Плашки поверх фильмов: разрешены"
        } else {
            "Плашки поверх фильмов: не разрешены — включите «Поверх других приложений»"
        }
        b.overlayStatus.setTextColor(Color.parseColor(if (ok) "#34D399" else "#FFB020"))
    }
}
