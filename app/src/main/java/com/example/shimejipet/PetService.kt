package com.example.shimejipet

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.os.Handler
import android.os.Looper

import kotlin.math.abs

class PetService : Service(), SharedPreferences.OnSharedPreferenceChangeListener {

    companion object {
        const val PREFS = "pet_settings"
        private const val CHANNEL = "hayati_channel"
        private const val NOTIFICATION_ID = 77
        private const val STOP_ACTION = "com.example.shimejipet.STOP"

        private const val FIRST_MESSAGE = "Hello, my love"
        private const val SECOND_MESSAGE = "I missed you!"
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var wm: WindowManager

    private var petRoot: FrameLayout? = null
    private var image: ImageView? = null
    private var effectsRoot: FrameLayout? = null
    private var speech: TextView? = null
    private var kiss: TextView? = null

    private var params: WindowManager.LayoutParams? = null
    private var effectParams: WindowManager.LayoutParams? = null

    private val handler = Handler(Looper.getMainLooper())
    private var hideSpeechRunnable: Runnable? = null
    private var hideKissRunnable: Runnable? = null

    private var side = 150
    private var x = 0f
    private var y = 0f
    private var ground = 0f

    private var dragging = false
    private var downX = 0f
    private var downY = 0f

    // Tap sequence: first message -> second message -> selected emojis -> repeat.
    private var tapStep = 0

    private var messages = listOf(FIRST_MESSAGE, SECOND_MESSAGE)
    private var emojis = ""

    override fun onCreate() {
        super.onCreate()

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        prefs.registerOnSharedPreferenceChangeListener(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        createChannel()
        startAsForeground()
        readSettings()

        if (!Settings.canDrawOverlays(this) || !PetImage.exists(this)) {
            stopSelf()
            return
        }

        try {
            createWindows()
        } catch (_: Exception) {
            stopSelf()
            return
        }

        refreshMetrics()

        val density = resources.displayMetrics.density
        val screenWidthDp = resources.displayMetrics.widthPixels / density
        x = ((screenWidthDp - side) / 2f).coerceAtLeast(0f)
        y = (ground - side).coerceAtLeast(0f)
        updatePosition()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP_ACTION) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL,
                "Hayati",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun startAsForeground() {
        val stopIntent = Intent(this, PetService::class.java).setAction(STOP_ACTION)
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openPendingIntent = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_heart)
            .setContentTitle("Hayati")
            .setContentText("Your soulmate is waiting for you.")
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    null,
                    "Stop",
                    stopPendingIntent
                ).build()
            )
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun readSettings() {
        side = prefs.getInt("size", 150).coerceIn(50, 260)
        val configured = prefs.getString(
            "messages",
            "$FIRST_MESSAGE|$SECOND_MESSAGE"
        ).orEmpty()

        val savedMessages = configured
            .split("|")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        messages = listOf(
            savedMessages.getOrNull(0) ?: FIRST_MESSAGE,
            savedMessages.getOrNull(1) ?: SECOND_MESSAGE
        )
        emojis = prefs.getString("emojis", "").orEmpty().trim()
    }

    private fun createWindows() {
        val density = resources.displayMetrics.density

        effectsRoot = FrameLayout(this)

        effectParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        wm.addView(effectsRoot, effectParams)

        petRoot = FrameLayout(this)

        image = ImageView(this).apply {
            setImageBitmap(BitmapFactory.decodeFile(PetImage.path(this@PetService)))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        petRoot?.addView(
            image,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        params = WindowManager.LayoutParams(
            (side * density).toInt(),
            (side * density).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        petRoot?.setOnTouchListener { _, event -> handleTouch(event) }
        wm.addView(petRoot, params)
    }

    private fun refreshMetrics() {
        val metrics = resources.displayMetrics
        val density = metrics.density
        val screenHeightDp = metrics.heightPixels / density
        val screenWidthDp = metrics.widthPixels / density

        val navBarId = resources.getIdentifier(
            "navigation_bar_height",
            "dimen",
            "android"
        )
        val navBarHeightDp = if (navBarId != 0) {
            resources.getDimension(navBarId) / density
        } else {
            0f
        }

        ground = screenHeightDp - navBarHeightDp
        x = x.coerceIn(0f, (screenWidthDp - side).coerceAtLeast(0f))
        y = y.coerceIn(0f, (ground - side).coerceAtLeast(0f))
    }

    private fun updatePosition() {
        val density = resources.displayMetrics.density
        params?.x = (x * density).toInt()
        params?.y = (y * density).toInt()

        try {
            if (petRoot?.isAttachedToWindow == true) {
                wm.updateViewLayout(petRoot, params)
            }
        } catch (_: Exception) {
        }

        // Keep an already-visible popup beside the pet while it is dragged.
        if (speech?.visibility == View.VISIBLE) positionPopup(speech, isEmoji = false)
        if (kiss?.visibility == View.VISIBLE) positionPopup(kiss, isEmoji = true)
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                dragging = false
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY

                if (abs(dx) > 8f || abs(dy) > 8f) {
                    dragging = true
                }

                if (dragging) {
                    val density = resources.displayMetrics.density
                    x += dx / density
                    y += dy / density
                    downX = event.rawX
                    downY = event.rawY
                    refreshMetrics()
                    updatePosition()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging && event.actionMasked == MotionEvent.ACTION_UP) {
                    handleTap()
                }
                dragging = false
                return true
            }
        }

        return true
    }

    private fun handleTap() {
        // A new tap immediately dismisses any visible text bubble, then performs
        // the next action in the tap cycle.
        if (speech?.visibility == View.VISIBLE) hideSpeechNow()

        when (tapStep) {
            0 -> showSpeech(messages[0])
            1 -> showSpeech(messages[1])
            2 -> showKiss()
        }

        tapStep = (tapStep + 1) % 3
    }

    private fun showSpeech(message: String) {
        val root = effectsRoot ?: return
        hideKissNow()

        if (speech == null) {
            speech = TextView(this).apply {
                textSize = 14f
                setTextColor(Color.rgb(57, 37, 33))
                setPadding(dp(14), dp(10), dp(14), dp(10))
                maxWidth = (resources.displayMetrics.widthPixels * 0.62f).toInt()
                setLineSpacing(dp(2).toFloat(), 1f)
                background = GradientDrawable().apply {
                    setColor(Color.rgb(250, 246, 239))
                    cornerRadius = dp(18).toFloat()
                    setStroke(dp(2), Color.rgb(91, 58, 49))
                }
                elevation = dp(8).toFloat()
                visibility = View.GONE
            }

            root.addView(
                speech,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        speech?.text = message
        speech?.visibility = View.VISIBLE
        positionPopup(speech, isEmoji = false)

        hideSpeechRunnable?.let(handler::removeCallbacks)
        hideSpeechRunnable = Runnable {
            speech?.visibility = View.GONE
        }
        handler.postDelayed(hideSpeechRunnable!!, 10_000L)
    }

    private fun showKiss() {
        val root = effectsRoot ?: return
        hideSpeechNow()
        if (emojis.isBlank()) {
            hideKissNow()
            return
        }

        if (kiss == null) {
            kiss = TextView(this).apply {
                textSize = 27f
                setTextColor(Color.WHITE)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = GradientDrawable().apply {
                    setColor(Color.rgb(112, 65, 57))
                    cornerRadius = dp(24).toFloat()
                }
                elevation = dp(8).toFloat()
                visibility = View.GONE
            }

            root.addView(
                kiss,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        kiss?.text = emojis
        kiss?.visibility = View.VISIBLE
        positionPopup(kiss, isEmoji = true)
        kiss?.alpha = 0f
        kiss?.scaleX = 0.65f
        kiss?.scaleY = 0.65f
        kiss?.animate()
            ?.alpha(1f)
            ?.scaleX(1f)
            ?.scaleY(1f)
            ?.setDuration(220L)
            ?.start()

        hideKissRunnable?.let(handler::removeCallbacks)
        hideKissRunnable = Runnable {
            kiss?.animate()?.alpha(0f)?.setDuration(180L)?.withEndAction {
                kiss?.visibility = View.GONE
            }?.start()
        }
        handler.postDelayed(hideKissRunnable!!, 2_000L)
    }

    /**
     * Keep the two popup types in separate zones around the pet.
     * The emoji popup sits above the pet; the message bubble sits below it.
     * Both are placed beside (not over) the pet and clamped to the screen.
     */
    private fun positionPopup(view: TextView?, isEmoji: Boolean) {
        view ?: return
        val density = resources.displayMetrics.density
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val gap = dp(8)
        val edge = dp(6)

        // Constrain popup width so long messages remain readable without
        // extending beyond the display.
        view.maxWidth = (screenWidth * 0.62f).toInt().coerceAtLeast(dp(120))
        view.measure(
            View.MeasureSpec.makeMeasureSpec(screenWidth - edge * 2, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(screenHeight - edge * 2, View.MeasureSpec.AT_MOST)
        )

        val popupWidth = view.measuredWidth.coerceAtMost(screenWidth - edge * 2)
        val popupHeight = view.measuredHeight.coerceAtMost(screenHeight - edge * 2)
        val petLeft = (x * density).toInt()
        val petTop = (y * density).toInt()
        val petRight = petLeft + (side * density).toInt()
        val petBottom = petTop + (side * density).toInt()

        // Prefer the right side. If there is insufficient room, use the left.
        val rightX = petRight + gap
        val leftX = petLeft - popupWidth - gap
        val popupX = when {
            rightX + popupWidth <= screenWidth - edge -> rightX
            leftX >= edge -> leftX
            else -> (screenWidth - popupWidth - edge).coerceAtLeast(edge)
        }

        // Separate vertical zones prevent the emoji and message positions from
        // colliding: emoji above the pet, message below the pet. If the pet is
        // close to a screen edge, keep the popup beside it and clamp safely.
        val preferredY = if (isEmoji) {
            petTop - popupHeight - gap
        } else {
            petBottom + gap
        }
        val fallbackY = if (isEmoji) {
            petTop + gap
        } else {
            petBottom - popupHeight - gap
        }
        val maxY = (screenHeight - popupHeight - edge).coerceAtLeast(edge)
        val chosenY = if (preferredY in edge..maxY) preferredY else fallbackY
        view.x = popupX.coerceIn(edge, (screenWidth - popupWidth - edge).coerceAtLeast(edge)).toFloat()
        view.y = chosenY.coerceIn(edge, maxY).toFloat()
    }

    private fun hideSpeechNow() {
        hideSpeechRunnable?.let(handler::removeCallbacks)
        speech?.visibility = View.GONE
    }

    private fun hideKissNow() {
        hideKissRunnable?.let(handler::removeCallbacks)
        kiss?.animate()?.cancel()
        kiss?.visibility = View.GONE
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    override fun onSharedPreferenceChanged(
        sharedPreferences: SharedPreferences?,
        key: String?
    ) {
        readSettings()

        if (key == "size") {
            val density = resources.displayMetrics.density
            params?.width = (side * density).toInt()
            params?.height = (side * density).toInt()
            refreshMetrics()
            updatePosition()
        }

    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshMetrics()
        updatePosition()
    }

    override fun onDestroy() {
        super.onDestroy()

        prefs.unregisterOnSharedPreferenceChangeListener(this)
        hideSpeechRunnable?.let(handler::removeCallbacks)
        hideKissRunnable?.let(handler::removeCallbacks)

        try {
            petRoot?.let { wm.removeView(it) }
        } catch (_: Exception) {
        }

        try {
            effectsRoot?.let { wm.removeView(it) }
        } catch (_: Exception) {
        }

        petRoot = null
        effectsRoot = null
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
