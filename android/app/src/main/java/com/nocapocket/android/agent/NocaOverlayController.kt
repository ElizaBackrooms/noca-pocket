package com.nocapocket.android.agent

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.nocapocket.android.MainActivity
import kotlin.math.abs

data class OverlaySnapshot(
    val visible: Boolean = false,
    val statusTitle: String = "NOCA Live",
    val statusDetail: String = "Listening…",
    val phase: VoicePhase = VoicePhase.IDLE,
    val durationSeconds: Int = 0
)

/**
 * Calm, draggable cream floating Live Call & Action pill drawn via
 * WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY directly on top of ANY app
 * (Chrome, YouTube, Messages, Settings, etc.).
 *
 * Uses TYPE_ACCESSIBILITY_OVERLAY so NO extra "Display over other apps" permission
 * prompt is ever required once Accessibility is enabled!
 * Uses FLAG_NOT_FOCUSABLE so it never steals keyboard focus or blocks taps inside apps.
 */
class NocaOverlayController(private val service: AccessibilityService) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = service.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager

    private var rootView: LinearLayout? = null
    private var statusDot: View? = null
    private var titleView: TextView? = null
    private var detailView: TextView? = null
    private var micButton: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var attached = false
    private var latestSnapshot = OverlaySnapshot()

    var onMicOrInterrupt: (() -> Unit)? = null
    var onEndCall: (() -> Unit)? = null

    fun update(snapshot: OverlaySnapshot) {
        latestSnapshot = snapshot
        mainHandler.post {
            if (!snapshot.visible) {
                hideInternal()
                return@post
            }
            ensureAttached()
            bindSnapshot(snapshot)
        }
    }

    fun hide() {
        latestSnapshot = OverlaySnapshot(visible = false)
        mainHandler.post { hideInternal() }
    }

    fun release() {
        mainHandler.post {
            hideInternal()
            rootView = null
            statusDot = null
            titleView = null
            detailView = null
            micButton = null
            layoutParams = null
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            service.resources.displayMetrics
        ).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureAttached() {
        if (attached && rootView != null) return
        if (rootView == null) {
            buildView()
        }
        val view = rootView ?: return
        val params = layoutParams ?: WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dp(48)
        }.also { layoutParams = it }

        runCatching {
            windowManager.addView(view, params)
            attached = true
        }
    }

    private fun hideInternal() {
        if (!attached) return
        val view = rootView ?: return
        runCatching { windowManager.removeViewImmediate(view) }
        attached = false
    }

    private fun bindSnapshot(snapshot: OverlaySnapshot) {
        val mins = snapshot.durationSeconds / 60
        val secs = snapshot.durationSeconds % 60
        val timer = String.format("%02d:%02d", mins, secs)
        titleView?.text = if (snapshot.durationSeconds > 0 || snapshot.statusTitle.startsWith("Live")) {
            "${snapshot.statusTitle} · $timer"
        } else {
            snapshot.statusTitle
        }
        detailView?.text = snapshot.statusDetail

        val dotColor = when (snapshot.phase) {
            VoicePhase.LISTENING -> Color.parseColor("#526B53")
            VoicePhase.THINKING -> Color.parseColor("#A67834")
            VoicePhase.SPEAKING -> Color.parseColor("#4E6D8C")
            VoicePhase.IDLE -> Color.parseColor("#7D8A7B")
        }
        (statusDot?.background as? GradientDrawable)?.setColor(dotColor)

        micButton?.text = when (snapshot.phase) {
            VoicePhase.LISTENING -> "Send"
            VoicePhase.SPEAKING -> "Stop"
            else -> "Mic"
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildView() {
        val pill = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(10), dp(8))
            elevation = dp(10).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(Color.parseColor("#F5FCF9F2"))
                setStroke(dp(1), Color.parseColor("#C7BFA9"))
            }
        }

        // Pulsing status dot
        val dot = View(service).apply {
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                marginEnd = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#526B53"))
            }
        }
        statusDot = dot
        pill.addView(dot)

        // Status text block (tapping opens NOCA Pocket back up)
        val textCol = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(10)
            }
            setOnClickListener {
                val openApp = Intent(service, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                runCatching { service.startActivity(openApp) }
            }
        }

        val title = TextView(service).apply {
            text = "Live Call"
            setTextColor(Color.parseColor("#2B2721"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
        }
        titleView = title
        textCol.addView(title)

        val detail = TextView(service).apply {
            text = "Listening…"
            setTextColor(Color.parseColor("#5B5449"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(155)
        }
        detailView = detail
        textCol.addView(detail)
        pill.addView(textCol)

        // Compact Mic / Interrupt button
        val micBtn = makeActionChip(
            label = "Mic",
            bgHex = "#EAEFE6",
            fgHex = "#344B36"
        ) {
            onMicOrInterrupt?.invoke()
        }
        (micBtn.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(6)
        micButton = micBtn
        pill.addView(micBtn)

        // Compact End Call button
        val endBtn = makeActionChip(
            label = "End",
            bgHex = "#9E3F37",
            fgHex = "#FCF9F2"
        ) {
            onEndCall?.invoke()
        }
        pill.addView(endBtn)

        // Drag support anywhere on screen
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var dragging = false

        pill.setOnTouchListener { _, event ->
            val lp = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    dragging = false
                    false
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        dragging = true
                        lp.x = initialX + dx
                        lp.y = (initialY + dy).coerceAtLeast(dp(24))
                        if (attached) {
                            runCatching { windowManager.updateViewLayout(pill, lp) }
                        }
                        true
                    } else false
                }

                MotionEvent.ACTION_UP -> dragging
                else -> false
            }
        }

        rootView = pill
    }

    private fun makeActionChip(
        label: String,
        bgHex: String,
        fgHex: String,
        onClick: () -> Unit
    ): TextView {
        return TextView(service).apply {
            text = label
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor(bgHex))
            }
            setOnClickListener { onClick() }
        }
    }
}
