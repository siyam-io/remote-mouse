package com.siyam.remotemouse

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.tanh

class MainActivity : Activity() {
    // Theme colors
    private val bgPrimary = Color.parseColor("#0A0E17")
    private val bgCard = Color.parseColor("#131A29")
    private val bgSurface = Color.parseColor("#1A233A")
    private val accentCyan = Color.parseColor("#00E5FF")
    private val accentGreen = Color.parseColor("#00E676")
    private val accentRed = Color.parseColor("#FF3D71")
    private val textSecondary = Color.parseColor("#94A3B8")

    private lateinit var prefs: SharedPreferences
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sendExecutor = Executors.newSingleThreadExecutor()

    private var ws: WsClient? = null
    @Volatile private var connected = false
    @Volatile private var connecting = false
    private var hostIp = "192.168.0.105"
    private var pcName = "My PC"
    private var latencyMs = 0
    private var lastPingAt = 0L

    // Settings (Haptic OFF by default per user preference)
    private var hapticEnabled = false
    private var cursorSens = 1.2f
    private var scrollSens = 1.0f
    private var keepScreenOn = true

    // AudioRelay (PC -> Phone)
    private var audioTrack: AudioTrack? = null
    @Volatile private var isRelayStreaming = false
    @Volatile private var relayVolume = 100

    // Send Mic (Phone -> PC)
    private var audioRecord: AudioRecord? = null
    @Volatile private var isMicSending = false
    @Volatile private var micGain = 1.8

    // UI References
    private lateinit var statusPill: TextView
    private lateinit var btnMic: TextView
    private lateinit var btnRelay: TextView
    private lateinit var relayBanner: LinearLayout
    private lateinit var relayVolLabel: TextView
    private lateinit var relaySeek: SeekBar
    private lateinit var micBanner: LinearLayout
    private lateinit var scrollHud: TextView

    private var pingTimer: Runnable? = null
    private var reconnectTimer: Runnable? = null
    private var heartbeatTimer: Runnable? = null
    private var scrollHoldRunnable: Runnable? = null
    private var kbdInputRef: EditText? = null
    private var lastSyncedText = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("remote_mouse_prefs", Context.MODE_PRIVATE)
        hostIp = prefs.getString("host_ip", "192.168.0.105") ?: "192.168.0.105"
        hapticEnabled = prefs.getBoolean("haptic", false)
        cursorSens = prefs.getFloat("cursor_sens", 1.2f)
        scrollSens = prefs.getFloat("scroll_sens", 1.0f)
        keepScreenOn = prefs.getBoolean("keep_screen", true)
        if (keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContentView(buildRootLayout())
        connectToPc(hostIp)

        // If saved IP is not reachable within 3s on startup, auto-scan Wi-Fi subnet and connect automatically
        mainHandler.postDelayed({
            if (!connected) {
                autoFindPcAndConnect(null)
            }
        }, 3000)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun roundedBg(color: Int, radiusDp: Int, strokeColor: Int? = null, strokeWidthDp: Int = 1): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(strokeWidthDp), strokeColor)
        }
    }

    private fun haptic(ms: Long = 18) {
        if (!hapticEnabled) return
        try {
            val vib = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(ms)
            }
        } catch (_: Exception) {}
    }

    private fun buildRootLayout(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgPrimary)
            layoutParams = LinearLayout.LayoutParams(-1, -1)
        }

        // 1. Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(bgCard)
            layoutParams = LinearLayout.LayoutParams(-1, dp(54))
        }

        statusPill = TextView(this).apply {
            text = "● Tap to Connect"
            textSize = 12f
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = roundedBg(bgSurface, 16, accentRed)
            setOnClickListener { showConnectDialog() }
        }
        header.addView(statusPill, LinearLayout.LayoutParams(0, -2, 1f))

        fun headerBtn(label: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = roundedBg(bgSurface, 10, Color.argb(40, 255, 255, 255))
                setOnClickListener { haptic(); onClick() }
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(5) }
            }
        }

        btnMic = headerBtn("🎤") { toggleMic() }
        btnRelay = headerBtn("🎧") { toggleAudioRelay() }
        val btnQr = headerBtn("📷") { openQrScanner() }
        val btnKbd = headerBtn("⌨") { showKeyboardDialog() }
        val btnMenu = headerBtn("☰") { showMenuDialog() }
        header.addView(btnMic)
        header.addView(btnRelay)
        header.addView(btnQr)
        header.addView(btnKbd)
        header.addView(btnMenu)
        root.addView(header)

        // 2. AudioRelay Banner (hidden by default)
        relayBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedBg(bgCard, 12, accentCyan)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(dp(8), dp(6), dp(8), dp(2))
            }
        }
        val relayTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val relayTitle = TextView(this).apply {
            text = "🎧 PC AUDIO TO MOBILE • 48kHz"
            textSize = 11f
            setTextColor(Color.WHITE)
        }
        relayVolLabel = TextView(this).apply {
            text = "100%"
            textSize = 12f
            setTextColor(accentCyan)
            setPadding(dp(8), 0, dp(8), 0)
        }
        val btnStopRelay = TextView(this).apply {
            text = "Stop"
            textSize = 11f
            setTextColor(accentRed)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = roundedBg(Color.argb(40, 255, 61, 113), 6, accentRed)
            setOnClickListener { haptic(); stopAudioRelay() }
        }
        relayTop.addView(relayTitle, LinearLayout.LayoutParams(0, -2, 1f))
        relayTop.addView(relayVolLabel)
        relayTop.addView(btnStopRelay)
        relayBanner.addView(relayTop)

        relaySeek = SeekBar(this).apply {
            max = 800
            progress = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    relayVolume = p
                    relayVolLabel.text = "$p%"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        relayBanner.addView(relaySeek)

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        for (p in listOf(100, 250, 500, 800)) {
            val chip = TextView(this).apply {
                text = "$p%"
                textSize = 10f
                setTextColor(accentCyan)
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = roundedBg(bgSurface, 6)
                setOnClickListener {
                    haptic()
                    relayVolume = p
                    relaySeek.progress = p
                    relayVolLabel.text = "$p%"
                }
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) }
            }
            presetRow.addView(chip)
        }
        relayBanner.addView(presetRow)
        root.addView(relayBanner)

        // 3. Send Mic Banner (hidden by default)
        micBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedBg(bgCard, 12, accentRed)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(dp(8), dp(6), dp(8), dp(2))
            }
        }
        val micLabel = TextView(this).apply {
            text = "🎤 PHONE MIC -> PC LIVE"
            textSize = 11f
            setTextColor(Color.WHITE)
        }
        micBanner.addView(micLabel, LinearLayout.LayoutParams(0, -2, 1f))
        for (g in listOf(1.0, 1.8, 2.8, 4.0)) {
            val chip = TextView(this).apply {
                text = "${g}x"
                textSize = 10f
                setTextColor(Color.WHITE)
                setPadding(dp(7), dp(3), dp(7), dp(3))
                background = roundedBg(bgSurface, 6)
                setOnClickListener { haptic(); micGain = g }
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4) }
            }
            micBanner.addView(chip)
        }
        val btnStopMic = TextView(this).apply {
            text = "✕"
            textSize = 13f
            setTextColor(accentRed)
            setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener { haptic(); stopMic() }
        }
        micBanner.addView(btnStopMic)
        root.addView(micBanner)

        // 4. Center Trackpad + Slide Scroller
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }

        val trackpadContainer = android.widget.FrameLayout(this).apply {
            background = roundedBg(bgCard, 16, Color.argb(35, 255, 255, 255))
            layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
        }
        val trackHint = TextView(this).apply {
            text = "TRACKPAD\n1-Tap: Left • 2-Tap: Right • 2-Drag: Scroll"
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(Color.argb(90, 255, 255, 255))
        }
        trackpadContainer.addView(trackHint, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        scrollHud = TextView(this).apply {
            text = ""
            textSize = 11.5f
            visibility = View.GONE
            setTextColor(accentCyan)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = roundedBg(bgSurface, 16, accentCyan)
        }
        trackpadContainer.addView(scrollHud, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(12)
        })

        attachTrackpadTouch(trackpadContainer)
        center.addView(trackpadContainer)

        // Slide Scroller
        val scrollerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(bgCard, 16, Color.argb(35, 255, 255, 255))
            layoutParams = LinearLayout.LayoutParams(dp(44), -1).apply { leftMargin = dp(6) }
        }
        val btnUp = TextView(this).apply {
            text = "▲"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(accentCyan)
            layoutParams = LinearLayout.LayoutParams(-1, dp(38))
        }
        attachScrollHold(btnUp, "up")
        scrollerBox.addView(btnUp)

        val scrollTrack = View(this).apply {
            background = roundedBg(Color.argb(30, 0, 229, 255), 10)
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply {
                setMargins(dp(6), dp(4), dp(6), dp(4))
            }
        }
        attachSlideScrollerTouch(scrollTrack)
        scrollerBox.addView(scrollTrack)

        val btnDown = TextView(this).apply {
            text = "▼"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(accentCyan)
            layoutParams = LinearLayout.LayoutParams(-1, dp(38))
        }
        attachScrollHold(btnDown, "down")
        scrollerBox.addView(btnDown)

        center.addView(scrollerBox)
        root.addView(center)

        // 5. Quick Volume Strip (Enlarged for easy mobile tapping)
        val volStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(5), dp(8), dp(5))
            setBackgroundColor(Color.argb(120, 0, 0, 0))
            layoutParams = LinearLayout.LayoutParams(-1, dp(54))
        }
        fun volBtn(label: String, action: String): TextView {
            return TextView(this).apply {
                text = label
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = roundedBg(bgSurface, 10, Color.argb(45, 255, 255, 255))
                setOnClickListener {
                    haptic()
                    sendJson(JSONObject().put("type", "volume").put("action", action))
                }
                layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                }
            }
        }
        volStrip.addView(volBtn("🔉 Vol -", "down"))
        volStrip.addView(volBtn("🔇 Mute", "mute"))
        volStrip.addView(volBtn("🔊 Vol +", "up"))
        root.addView(volStrip)

        // 6. 3 Hardware Mouse Buttons
        val btnBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(bgCard)
            layoutParams = LinearLayout.LayoutParams(-1, dp(54))
        }
        fun mouseBtn(label: String, btn: String, weight: Float, color: Int = Color.WHITE): TextView {
            return TextView(this).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(color)
                setOnClickListener {
                    haptic(25)
                    sendJson(JSONObject().put("type", "mouse_click").put("button", btn))
                }
                layoutParams = LinearLayout.LayoutParams(0, -1, weight)
            }
        }
        btnBar.addView(mouseBtn("Left Click", "left", 1.0f))
        btnBar.addView(View(this).apply { setBackgroundColor(Color.argb(35, 255, 255, 255)) }, LinearLayout.LayoutParams(1, -1))
        btnBar.addView(mouseBtn("Middle", "middle", 0.65f, textSecondary))
        btnBar.addView(View(this).apply { setBackgroundColor(Color.argb(35, 255, 255, 255)) }, LinearLayout.LayoutParams(1, -1))
        btnBar.addView(mouseBtn("Right Click", "right", 1.0f))
        root.addView(btnBar)

        return root
    }

    private fun attachTrackpadTouch(view: View) {
        var lastX = 0f
        var lastY = 0f
        var startTime = 0L
        var totalDist = 0f
        var maxPointers = 0
        var lastTwoY = 0f
        var twoFingerAccum = 0f

        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = ev.x
                    lastY = ev.y
                    startTime = System.currentTimeMillis()
                    totalDist = 0f
                    maxPointers = 1
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    maxPointers = max(maxPointers, ev.pointerCount)
                    if (ev.pointerCount == 2) {
                        lastTwoY = (ev.getY(0) + ev.getY(1)) / 2f
                        twoFingerAccum = 0f
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (ev.pointerCount == 1 && maxPointers == 1) {
                        val rawDx = ev.x - lastX
                        val rawDy = ev.y - lastY
                        lastX = ev.x
                        lastY = ev.y
                        val dist = hypot(rawDx, rawDy)
                        totalDist += dist
                        val accel = if (dist > 8) 1.4f else if (dist > 3) 1.15f else 1.0f
                        val dx = (rawDx * cursorSens * accel).roundToInt()
                        val dy = (rawDy * cursorSens * accel).roundToInt()
                        if (dx != 0 || dy != 0) {
                            sendJson(JSONObject().put("type", "mouse_move").put("dx", dx).put("dy", dy))
                        }
                    } else if (ev.pointerCount >= 2) {
                        val avgY = (ev.getY(0) + ev.getY(1)) / 2f
                        val rawDy = avgY - lastTwoY
                        lastTwoY = avgY
                        twoFingerAccum += rawDy * scrollSens
                        val threshold = 18f * resources.displayMetrics.density
                        if (abs(twoFingerAccum) >= threshold) {
                            val steps = (twoFingerAccum / threshold).toInt()
                            twoFingerAccum -= steps * threshold
                            sendJson(JSONObject().put("type", "mouse_scroll").put("dy", steps))
                            showScrollHud(if (steps > 0) "Scroll Down ↓" else "Scroll Up ↑")
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val dur = System.currentTimeMillis() - startTime
                    if (dur < 240 && totalDist < 18f * resources.displayMetrics.density) {
                        if (maxPointers == 1) {
                            haptic(25)
                            sendJson(JSONObject().put("type", "mouse_click").put("button", "left"))
                        } else if (maxPointers >= 2) {
                            haptic(25)
                            sendJson(JSONObject().put("type", "mouse_click").put("button", "right"))
                        }
                    }
                }
            }
            true
        }
    }

    private fun attachSlideScrollerTouch(view: View) {
        var lastY = 0f
        var accum = 0f
        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastY = ev.y
                    accum = 0f
                    haptic(10)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = ev.y - lastY
                    lastY = ev.y
                    accum += dy * scrollSens
                    val chunk = 18f * resources.displayMetrics.density
                    if (abs(accum) >= chunk) {
                        val steps = (accum / chunk).toInt()
                        accum -= steps * chunk
                        sendJson(JSONObject().put("type", "mouse_scroll").put("dy", steps))
                        showScrollHud(if (steps > 0) "Scroll Down ↓" else "Scroll Up ↑")
                        haptic(8)
                    }
                }
            }
            true
        }
    }

    private fun attachScrollHold(view: View, dir: String) {
        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val step = if (dir == "down") 2 else -2
                    sendJson(JSONObject().put("type", "mouse_scroll").put("dy", step))
                    showScrollHud(if (dir == "down") "Scroll Down ↓" else "Scroll Up ↑")
                    haptic(12)
                    scrollHoldRunnable?.let { mainHandler.removeCallbacks(it) }
                    val r = object : Runnable {
                        override fun run() {
                            sendJson(JSONObject().put("type", "mouse_scroll").put("dy", step))
                            mainHandler.postDelayed(this, 110)
                        }
                    }
                    scrollHoldRunnable = r
                    mainHandler.postDelayed(r, 110)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    scrollHoldRunnable?.let { mainHandler.removeCallbacks(it) }
                    scrollHoldRunnable = null
                }
            }
            true
        }
    }

    private fun showScrollHud(txt: String) {
        scrollHud.text = txt
        scrollHud.visibility = View.VISIBLE
        mainHandler.removeCallbacksAndMessages("hud")
        mainHandler.postDelayed({ scrollHud.visibility = View.GONE }, 450)
    }

    private fun connectToPc(ip: String) {
        reconnectTimer?.let { mainHandler.removeCallbacks(it) }
        pingTimer?.let { mainHandler.removeCallbacks(it) }
        ws?.close()
        connecting = true
        connected = false
        updateStatusUi()

        thread(isDaemon = true) {
            var opened = false
            val client = WsClient(
                onOpen = {
                    opened = true
                    connected = true
                    connecting = false
                    mainHandler.post {
                        updateStatusUi()
                        if (isRelayStreaming) {
                            sendJson(JSONObject().put("type", "start_pc_audio_stream"))
                        }
                        startPingLoop()
                    }
                },
                onText = { raw -> handleJson(raw) },
                onBinary = { bytes ->
                    if (isRelayStreaming && bytes.size > 2) {
                        if (!(bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte())) {
                            writeBoostedPcm(bytes, relayVolume)
                        }
                    }
                },
                onClose = {
                    connected = false
                    connecting = false
                    mainHandler.post {
                        updateStatusUi()
                        scheduleReconnect()
                    }
                }
            )
            ws = client
            client.connect(ip, 3443, true)
            // If TLS on 3443 failed quickly, fallback to WS on 3000
            Thread.sleep(2600)
            if (!opened && !connected) {
                client.close()
                val wsFallback = WsClient(
                    onOpen = {
                        connected = true
                        connecting = false
                        mainHandler.post {
                            updateStatusUi()
                            if (isRelayStreaming) {
                                sendJson(JSONObject().put("type", "start_pc_audio_stream"))
                            }
                            startPingLoop()
                        }
                    },
                    onText = { raw -> handleJson(raw) },
                    onBinary = { bytes ->
                        if (isRelayStreaming && bytes.size > 2) {
                            if (!(bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte())) {
                                writeBoostedPcm(bytes, relayVolume)
                            }
                        }
                    },
                    onClose = {
                        connected = false
                        connecting = false
                        mainHandler.post {
                            updateStatusUi()
                            scheduleReconnect()
                        }
                    }
                )
                ws = wsFallback
                wsFallback.connect(ip, 3000, false)
            }
        }
    }

    private fun startPingLoop() {
        pingTimer?.let { mainHandler.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (connected) {
                    lastPingAt = System.currentTimeMillis()
                    sendJson(JSONObject().put("type", "ping"))
                    mainHandler.postDelayed(this, 3000)
                }
            }
        }
        pingTimer = r
        mainHandler.post(r)
    }

    private fun scheduleReconnect() {
        reconnectTimer?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            if (!connected && !connecting) connectToPc(hostIp)
        }
        reconnectTimer = r
        mainHandler.postDelayed(r, 2000)
    }

    private fun handleJson(raw: String) {
        try {
            val obj = JSONObject(raw)
            when (obj.optString("type")) {
                "pong" -> {
                    latencyMs = (System.currentTimeMillis() - lastPingAt).toInt().coerceAtLeast(1)
                    mainHandler.post { updateStatusUi() }
                }
                "device_info" -> {
                    val name = obj.optString("pcName")
                    if (name.isNotEmpty()) {
                        pcName = name
                        mainHandler.post { updateStatusUi() }
                    }
                }
                "text_focus" -> {
                    val txt = obj.optString("text")
                    mainHandler.post {
                        kbdInputRef?.let { et ->
                            if (et.text.toString() != txt) {
                                lastSyncedText = txt
                                et.setText(txt)
                                et.setSelection(txt.length)
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {}
    }

    private fun sendJson(obj: JSONObject) {
        val text = obj.toString()
        sendExecutor.execute { ws?.sendText(text) }
    }

    private fun updateStatusUi() {
        if (connected) {
            statusPill.text = "● $pcName • ${latencyMs}ms"
            statusPill.background = roundedBg(bgSurface, 16, accentGreen)
        } else if (connecting) {
            statusPill.text = "● Connecting $hostIp..."
            statusPill.background = roundedBg(bgSurface, 16, Color.parseColor("#FFAA00"))
        } else {
            statusPill.text = "● Tap to Connect ($hostIp)"
            statusPill.background = roundedBg(bgSurface, 16, accentRed)
        }
    }

    // =====================================
    // AUDIORELAY (PC -> PHONE, 48kHz, 800%)
    // =====================================
    private fun toggleAudioRelay() {
        if (isRelayStreaming) stopAudioRelay() else startAudioRelay()
    }

    private fun startAudioRelay() {
        if (isRelayStreaming) return
        val sr = 48000
        val minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(3840)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val fmt = AudioFormat.Builder().setSampleRate(sr).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val builder = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt).setBufferSizeInBytes(minBuf * 2).setTransferMode(AudioTrack.MODE_STREAM)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        audioTrack = builder.build()
        audioTrack?.play()
        isRelayStreaming = true
        sendJson(JSONObject().put("type", "start_pc_audio_stream"))

        heartbeatTimer?.let { mainHandler.removeCallbacks(it) }
        val hb = object : Runnable {
            override fun run() {
                if (isRelayStreaming && connected) {
                    sendJson(JSONObject().put("type", "pc_audio_heartbeat"))
                    mainHandler.postDelayed(this, 5000)
                }
            }
        }
        heartbeatTimer = hb
        mainHandler.postDelayed(hb, 5000)

        btnRelay.background = roundedBg(Color.argb(50, 0, 229, 255), 10, accentCyan)
        relayBanner.visibility = View.VISIBLE
    }

    private fun stopAudioRelay() {
        isRelayStreaming = false
        heartbeatTimer?.let { mainHandler.removeCallbacks(it) }
        sendJson(JSONObject().put("type", "stop_pc_audio_stream"))
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.release()
        } catch (_: Exception) {}
        audioTrack = null
        btnRelay.background = roundedBg(bgSurface, 10, Color.argb(40, 255, 255, 255))
        relayBanner.visibility = View.GONE
    }

    private fun writeBoostedPcm(raw: ByteArray, vol: Int) {
        val track = audioTrack ?: return
        val count = raw.size / 2
        if (count <= 0) return
        if (vol == 100) {
            track.write(raw, 0, count * 2)
            return
        }
        val out = ByteArray(count * 2)
        if (vol == 0) {
            track.write(out, 0, out.size)
            return
        }
        val mult = vol / 100.0
        for (i in 0 until count) {
            val lo = raw[i * 2].toInt() and 0xFF
            val hi = raw[i * 2 + 1].toInt()
            val norm = (((hi shl 8) or lo) / 32768.0) * mult
            val a = abs(norm)
            val shaped = if (a <= 0.75) norm else {
                val lim = 0.75 + 0.23 * tanh((a - 0.75) / 0.23)
                if (norm < 0) -lim else lim
            }
            val s = (shaped * 32767.0).toInt().coerceIn(-32768, 32767)
            out[i * 2] = (s and 0xFF).toByte()
            out[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        track.write(out, 0, out.size)
    }

    // =====================================
    // SEND MIC (PHONE -> PC, 16kHz)
    // =====================================
    private fun toggleMic() {
        if (isMicSending) stopMic() else startMic()
    }

    private fun startMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 9001)
            return
        }
        val sr = 16000
        val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(2048)
        try {
            audioRecord = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2)
            if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
                audioRecord?.release()
                audioRecord = null
                return
            }
            audioRecord?.startRecording()
            isMicSending = true
            btnMic.background = roundedBg(Color.argb(55, 255, 61, 113), 10, accentRed)
            micBanner.visibility = View.VISIBLE

            thread(isDaemon = true) {
                val buf = ByteArray(2048)
                while (isMicSending) {
                    val rec = audioRecord ?: break
                    val read = rec.read(buf, 0, buf.size)
                    if (read > 0) {
                        val out = ByteArray(read)
                        val g = micGain
                        val samples = read / 2
                        for (i in 0 until samples) {
                            val lo = buf[i * 2].toInt() and 0xFF
                            val hi = buf[i * 2 + 1].toInt()
                            val norm = (((hi shl 8) or lo) / 32768.0) * g
                            val a = abs(norm)
                            val shaped = if (a <= 0.75) norm else {
                                val lim = 0.75 + 0.23 * tanh((a - 0.75) / 0.23)
                                if (norm < 0) -lim else lim
                            }
                            val s = (shaped * 32767.0).toInt().coerceIn(-32768, 32767)
                            out[i * 2] = (s and 0xFF).toByte()
                            out[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                        }
                        if (connected) ws?.sendBinary(out)
                    }
                }
            }
        } catch (_: Exception) {
            stopMic()
        }
    }

    private fun stopMic() {
        isMicSending = false
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null
        btnMic.background = roundedBg(bgSurface, 10, Color.argb(40, 255, 255, 255))
        micBanner.visibility = View.GONE
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == 9001 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startMic()
        }
    }

    // =====================================
    // AUTO-FIND PC & CAMERA QR SCANNER
    // =====================================
    private fun getDeviceWifiPrefix(): String {
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return "192.168.0"
            var fallbackPrefix: String? = null
            for (ni in ifaces) {
                if (!ni.isUp || ni.isLoopback) continue
                val name = ni.name.lowercase()
                for (addr in ni.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val parts = ip.split(".")
                        if (parts.size == 4) {
                            val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
                            if (name.contains("wlan") || name.contains("wifi") || ip.startsWith("192.168.")) {
                                return prefix
                            }
                            if (fallbackPrefix == null) fallbackPrefix = prefix
                        }
                    }
                }
            }
            if (fallbackPrefix != null) return fallbackPrefix
        } catch (_: Exception) {}
        val savedParts = hostIp.split(".")
        return if (savedParts.size == 4) "${savedParts[0]}.${savedParts[1]}.${savedParts[2]}" else "192.168.0"
    }

    private fun autoFindPcAndConnect(onFinished: ((String?) -> Unit)? = null) {
        val prefix = getDeviceWifiPrefix()
        thread(isDaemon = true) {
            var foundIp: String? = null
            val lock = Any()
            val pool = Executors.newFixedThreadPool(48)
            for (i in 1..254) {
                val cand = "$prefix.$i"
                pool.execute {
                    if (foundIp != null) return@execute
                    for (port in listOf(3443, 3000)) {
                        try {
                            Socket().use { s ->
                                s.connect(InetSocketAddress(cand, port), 260)
                            }
                            synchronized(lock) {
                                if (foundIp == null) {
                                    foundIp = cand
                                }
                            }
                            break
                        } catch (_: Exception) {}
                    }
                }
            }
            pool.shutdown()
            while (!pool.isTerminated) {
                if (foundIp != null) break
                Thread.sleep(60)
            }
            pool.shutdownNow()
            val matched = foundIp
            mainHandler.post {
                if (matched != null) {
                    hostIp = matched
                    prefs.edit().putString("host_ip", matched).apply()
                    connectToPc(matched)
                }
                onFinished?.invoke(matched)
            }
        }
    }

    private fun openQrScanner() {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(this, QrScannerActivity::class.java), 9003)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 9003 && resultCode == RESULT_OK && data != null) {
            val raw = data.getStringExtra("scanned_text")?.trim() ?: return
            val ipRegex = Regex("""(\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3})""")
            val ip = ipRegex.find(raw)?.groupValues?.getOrNull(1) ?: raw
            if (ip.isNotEmpty()) {
                hostIp = ip
                prefs.edit().putString("host_ip", ip).apply()
                connectToPc(ip)
            }
        }
    }

    // =====================================
    // DIALOGS: CONNECT, KEYBOARD, MENU
    // =====================================
    private fun showConnectDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val input = EditText(this).apply {
            setText(hostIp)
            hint = "192.168.0.105"
            inputType = InputType.TYPE_CLASS_PHONE
        }
        layout.addView(input)

        val statusTxt = TextView(this).apply {
            text = "Wi-Fi Subnet: ${getDeviceWifiPrefix()}.*"
            textSize = 11.5f
            setTextColor(textSecondary)
            setPadding(0, dp(6), 0, dp(8))
        }
        layout.addView(statusTxt)

        lateinit var dialog: AlertDialog

        val btnQrScan = Button(this).apply {
            text = "📷 Scan QR Code (Camera)"
            setOnClickListener {
                dialog.dismiss()
                openQrScanner()
            }
        }
        layout.addView(btnQrScan)

        val btnScan = Button(this).apply { text = "🔍 Auto-Find PC & Connect" }
        btnScan.setOnClickListener {
            btnScan.isEnabled = false
            btnScan.text = "Scanning Wi-Fi..."
            statusTxt.text = "Scanning ${getDeviceWifiPrefix()}.1 - 254..."
            autoFindPcAndConnect { matched ->
                if (matched != null) {
                    dialog.dismiss()
                } else {
                    btnScan.isEnabled = true
                    btnScan.text = "🔍 Auto-Find PC & Connect"
                    statusTxt.text = "PC not found on ${getDeviceWifiPrefix()}.* — check server is ON!"
                }
            }
        }
        layout.addView(btnScan)

        dialog = AlertDialog.Builder(this)
            .setTitle("Connect to PC Server")
            .setView(layout)
            .setPositiveButton("Connect") { _, _ ->
                val ip = input.text.toString().trim()
                if (ip.isNotEmpty()) {
                    hostIp = ip
                    prefs.edit().putString("host_ip", ip).apply()
                    connectToPc(ip)
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()
    }

    private fun showKeyboardDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        val et = EditText(this).apply {
            hint = "Type to send to PC..."
            setText(lastSyncedText)
        }
        kbdInputRef = et
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val cur = s?.toString() ?: ""
                if (cur.length > lastSyncedText.length && cur.startsWith(lastSyncedText)) {
                    val added = cur.substring(lastSyncedText.length)
                    sendJson(JSONObject().put("type", "keyboard_type").put("text", added))
                } else if (cur.length < lastSyncedText.length && lastSyncedText.startsWith(cur)) {
                    val diff = lastSyncedText.length - cur.length
                    repeat(diff) { sendJson(JSONObject().put("type", "keyboard_key").put("key", "Backspace")) }
                } else if (cur.isNotEmpty() && cur != lastSyncedText) {
                    sendJson(JSONObject().put("type", "keyboard_type").put("text", cur))
                }
                lastSyncedText = cur
            }
        })
        layout.addView(et)

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun kBtn(label: String, action: () -> Unit): Button {
            return Button(this).apply {
                text = label
                textSize = 11f
                setOnClickListener { haptic(); action() }
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
        }
        row1.addView(kBtn("Esc") { sendJson(JSONObject().put("type", "keyboard_key").put("key", "Escape")) })
        row1.addView(kBtn("Tab") { sendJson(JSONObject().put("type", "keyboard_key").put("key", "Tab")) })
        row1.addView(kBtn("Back") { sendJson(JSONObject().put("type", "keyboard_key").put("key", "Backspace")) })
        row1.addView(kBtn("Enter") {
            sendJson(JSONObject().put("type", "keyboard_key").put("key", "Enter"))
            lastSyncedText = ""
            et.setText("")
        })
        layout.addView(row1)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(kBtn("Ctrl+C") { sendJson(JSONObject().put("type", "keyboard_combination").put("keys", JSONArray(listOf("Control", "c")))) })
        row2.addView(kBtn("Ctrl+V") { sendJson(JSONObject().put("type", "keyboard_combination").put("keys", JSONArray(listOf("Control", "v")))) })
        row2.addView(kBtn("Ctrl+Z") { sendJson(JSONObject().put("type", "keyboard_combination").put("keys", JSONArray(listOf("Control", "z")))) })
        row2.addView(kBtn("Win+H") { sendJson(JSONObject().put("type", "keyboard_key").put("key", "WinH")) })
        layout.addView(row2)

        AlertDialog.Builder(this)
            .setTitle("PC Keyboard")
            .setView(layout)
            .setOnDismissListener { kbdInputRef = null }
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showMenuDialog() {
        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }

        val mediaRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun mBtn(label: String, action: () -> Unit): Button {
            return Button(this).apply {
                text = label
                setOnClickListener { haptic(); action() }
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
        }
        mediaRow.addView(mBtn("⏮ Prev") { sendJson(JSONObject().put("type", "media_control").put("action", "prev")) })
        mediaRow.addView(mBtn("⏯ Play") { sendJson(JSONObject().put("type", "media_control").put("action", "playpause")) })
        mediaRow.addView(mBtn("⏭ Next") { sendJson(JSONObject().put("type", "media_control").put("action", "next")) })
        layout.addView(mediaRow)

        val slideRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        slideRow.addView(mBtn("Start (F5)") { sendJson(JSONObject().put("type", "presentation").put("action", "f5")) })
        slideRow.addView(mBtn("Exit (Esc)") { sendJson(JSONObject().put("type", "presentation").put("action", "escape")) })
        layout.addView(slideRow)

        val lblCursor = TextView(this).apply { text = "Cursor Sensitivity: ${"%.1f".format(cursorSens)}x"; setPadding(0, dp(10), 0, 0) }
        val seekCursor = SeekBar(this).apply {
            max = 26
            progress = ((cursorSens - 0.4f) * 10).roundToInt().coerceIn(0, 26)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    cursorSens = 0.4f + p / 10f
                    lblCursor.text = "Cursor Sensitivity: ${"%.1f".format(cursorSens)}x"
                    prefs.edit().putFloat("cursor_sens", cursorSens).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        layout.addView(lblCursor)
        layout.addView(seekCursor)

        val lblScroll = TextView(this).apply { text = "Scroll Speed: ${"%.1f".format(scrollSens)}x"; setPadding(0, dp(8), 0, 0) }
        val seekScroll = SeekBar(this).apply {
            max = 26
            progress = ((scrollSens - 0.4f) * 10).roundToInt().coerceIn(0, 26)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    scrollSens = 0.4f + p / 10f
                    lblScroll.text = "Scroll Speed: ${"%.1f".format(scrollSens)}x"
                    prefs.edit().putFloat("scroll_sens", scrollSens).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        layout.addView(lblScroll)
        layout.addView(seekScroll)

        val swHaptic = Switch(this).apply {
            text = "Haptic Feedback (Vibration)"
            isChecked = hapticEnabled
            setPadding(0, dp(10), 0, dp(6))
            setOnCheckedChangeListener { _, checked ->
                hapticEnabled = checked
                prefs.edit().putBoolean("haptic", checked).apply()
            }
        }
        layout.addView(swHaptic)

        val swScreen = Switch(this).apply {
            text = "Keep Screen On"
            isChecked = keepScreenOn
            setPadding(0, dp(6), 0, dp(6))
            setOnCheckedChangeListener { _, checked ->
                keepScreenOn = checked
                prefs.edit().putBoolean("keep_screen", checked).apply()
                if (checked) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        layout.addView(swScreen)

        scroll.addView(layout)
        AlertDialog.Builder(this)
            .setTitle("Media, Slides & Settings")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }

    override fun onDestroy() {
        stopAudioRelay()
        stopMic()
        ws?.close()
        sendExecutor.shutdownNow()
        super.onDestroy()
    }
}
