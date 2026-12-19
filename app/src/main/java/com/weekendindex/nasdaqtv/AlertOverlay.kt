package com.weekendindex.nasdaqtv

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.ArrayDeque

/**
 * Всплывающая плашка внизу экрана ПОВЕРХ других приложений (фильмов, видео и т. п.).
 * Показывается фоновым сервисом, когда приложение не на экране, поэтому для неё нужно
 * разрешение «Поверх других приложений» (SYSTEM_ALERT_WINDOW).
 *
 * Окно не фокусируемое и не перехватывает пульт — просмотр фильма не прерывается.
 */
object AlertOverlay {
    private const val SHOW_MS = 8500L
    private const val FADE_MS = 280L
    private const val GAP_MS = 220L
    private const val MAX_QUEUE = 6

    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Pair<String, AlertEngine.Event>>()
    private var showing = false
    private var currentView: View? = null
    private var hideTask: Runnable? = null

    fun canDraw(ctx: Context): Boolean = try {
        Settings.canDrawOverlays(ctx)
    } catch (_: Exception) {
        false
    }

    /** Показать события по очереди. Без разрешения тихо ничего не делает. */
    fun show(ctx: Context, title: String, events: List<AlertEngine.Event>) {
        if (events.isEmpty()) return
        val app = ctx.applicationContext
        if (!canDraw(app)) return
        events.forEach {
            if (queue.size < MAX_QUEUE) queue.addLast(title to it)
        }
        if (!showing) showNext(app)
    }

    /** Убрать плашку и очередь (например, при выключении уведомлений). */
    fun clear(ctx: Context) {
        queue.clear()
        val app = ctx.applicationContext
        hideTask?.let { main.removeCallbacks(it) }
        hideTask = null
        val v = currentView
        currentView = null
        showing = false
        if (v != null) {
            try {
                (app.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v)
            } catch (_: Exception) {
            }
        }
    }

    /** Открыть системный экран «Поверх других приложений». */
    fun openSettings(ctx: Context) {
        val app = ctx.applicationContext
        val candidates = listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${app.packageName}")),
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")),
        )
        for (base in candidates) {
            try {
                val i = Intent(base).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                app.startActivity(i)
                return
            } catch (_: Exception) {
            }
        }
    }

    private fun showNext(app: Context) {
        val item = queue.pollFirst()
        if (item == null) {
            showing = false
            return
        }
        showing = true
        val (title, e) = item
        try {
            val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val d = app.resources.displayMetrics.density
            val screenW = app.resources.displayMetrics.widthPixels
            val cardW = minOf((740f * d).toInt(), (screenW * 0.88f).toInt()).coerceAtLeast((280f * d).toInt())

            val v = buildView(app, title, e)
            val params = WindowManager.LayoutParams(
                cardW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = (56f * d).toInt()
            }

            v.alpha = 0f
            v.translationY = 70f * d
            wm.addView(v, params)
            currentView = v
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(FADE_MS)
                .start()

            val task = Runnable { hide(app, wm, v) }
            hideTask = task
            main.postDelayed(task, SHOW_MS)
        } catch (_: Exception) {
            // окно не добавилось (разрешение отозвано и т. п.) — пропускаем событие
            currentView = null
            showing = false
            main.postDelayed({ showNext(app) }, 500L)
        }
    }

    private fun hide(app: Context, wm: WindowManager, v: View) {
        hideTask = null
        val d = app.resources.displayMetrics.density
        v.animate()
            .alpha(0f)
            .translationY(44f * d)
            .setDuration(FADE_MS)
            .withEndAction {
                try {
                    wm.removeView(v)
                } catch (_: Exception) {
                }
                if (currentView === v) currentView = null
                main.postDelayed({ showNext(app) }, GAP_MS)
            }
            .start()
    }

    private fun buildView(ctx: Context, title: String, e: AlertEngine.Event): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * d + 0.5f).toInt()
        val up = e.up
        val accent = Color.parseColor(if (up) "#34D399" else "#FF5D6C")
        val fill = Color.parseColor(if (up) "#F2112B23" else "#F2341520")
        val stroke = Color.parseColor(if (up) "#9034D399" else "#90FF5D6C")

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20f * d
                setColor(fill)
                setStroke(dp(1.5f).coerceAtLeast(1), stroke)
            }
            setPadding(dp(22f), dp(16f), dp(28f), dp(16f))
            clipToPadding = false
        }

        val badge = TextView(ctx).apply {
            text = if (up) "▲" else "▼"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#06141F"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(Typeface.DEFAULT_BOLD)
            includeFontPadding = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accent)
            }
            layoutParams = LinearLayout.LayoutParams(dp(46f), dp(46f))
        }

        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(18f)
            }
        }

        val headline = TextView(ctx).apply {
            text = e.text
            setTextColor(Color.parseColor("#F5FAFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD))
            maxLines = 2
            includeFontPadding = false
        }
        val detail = TextView(ctx).apply {
            text = AlertEngine.detail(e, title)
            setTextColor(Color.parseColor("#C9D9E8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            maxLines = 2
            includeFontPadding = false
            setPadding(0, dp(5f), 0, 0)
        }
        texts.addView(headline)
        texts.addView(detail)

        row.addView(badge)
        row.addView(texts)
        row.contentDescription = headline.text.toString() + ", " + detail.text.toString()
        return row
    }
}
