package com.vpncore.local

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicBoolean

class VpnCoreService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private var packetThread: Thread? = null
    private var overlay: TextView? = null
    private var windowManager: WindowManager? = null
    private val running = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        isPrepared = true
        createChannel()
        startForeground(NOTIFICATION_ID, notification("Preparada · Internet permitido"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> showOverlay()
            ACTION_TOGGLE -> {
                if (tun == null) blockInternet() else allowInternet()
                showOverlay()
            }
            ACTION_STOP -> {
                allowInternet()
                removeOverlay()
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun blockInternet() {
        if (tun != null) return
        try {
            val established = Builder()
                .setSession("VPN CORE local blocker")
                .setMtu(1500)
                .addAddress("10.77.0.1", 32)
                .addRoute("0.0.0.0", 0)
                .addAddress("fd77:77::1", 128)
                .addRoute("::", 0)
                .establish()

            if (established == null) {
                updateNotification("No se pudo iniciar el bloqueo")
                return
            }
            tun = established
            isBlocked = true
            running.set(true)
            packetThread = Thread {
                try {
                    FileInputStream(established.fileDescriptor).use { input ->
                        val buffer = ByteArray(32767)
                        while (running.get()) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            // Los paquetes se descartan intencionalmente: no se reenvían.
                        }
                    }
                } catch (_: Exception) {
                    // Cerrar el descriptor termina el bucle de lectura.
                }
            }.apply {
                name = "VpnCorePacketDropper"
                isDaemon = true
                start()
            }
            updateNotification("Bloqueo activo · tráfico descartado")
        } catch (e: Exception) {
            tun?.close()
            tun = null
            running.set(false)
            updateNotification("Error al activar el bloqueo")
        }
    }

    private fun allowInternet() {
        running.set(false)
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        isBlocked = false
        packetThread = null
        updateNotification("Preparada · Internet permitido")
    }

    private fun showOverlay() {
        if (!android.provider.Settings.canDrawOverlays(this) || overlay != null) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val button = TextView(this).apply {
            text = if (tun == null) "VPN\nOFF" else "VPN\nON"
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (tun == null) Color.rgb(92, 35, 130) else Color.rgb(18, 145, 82))
                setStroke(3, Color.rgb(218, 105, 255))
            }
            elevation = 12f
        }
        val params = WindowManager.LayoutParams(
            dp(64), dp(64),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(18)
            y = dp(180)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        button.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    startX = params.x; startY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (kotlin.math.abs(dx) > dp(5) || kotlin.math.abs(dy) > dp(5)) moved = true
                    params.x = startX + dx
                    params.y = startY + dy
                    try { windowManager?.updateViewLayout(view, params) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        if (tun == null) blockInternet() else allowInternet()
                        updateOverlay()
                    }
                    true
                }
                else -> true
            }
        }
        overlay = button
        try { windowManager?.addView(button, params) } catch (_: Exception) { overlay = null }
    }

    private fun updateOverlay() {
        overlay?.apply {
            text = if (tun == null) "VPN\nOFF" else "VPN\nON"
            val bg = background as? GradientDrawable
            bg?.setColor(if (tun == null) Color.rgb(92, 35, 130) else Color.rgb(18, 145, 82))
        }
    }

    private fun removeOverlay() {
        try { overlay?.let { windowManager?.removeView(it) } } catch (_: Exception) {}
        overlay = null
    }

    private fun notification(message: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        )
        val builder = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        return builder.setContentTitle("VPN CORE")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(message: String) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification(message))
        updateOverlay()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID, "VPN CORE", NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        allowInternet()
        isPrepared = false
        removeOverlay()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.vpncore.local.START"
        const val ACTION_TOGGLE = "com.vpncore.local.TOGGLE"
        const val ACTION_STOP = "com.vpncore.local.STOP"
        private const val CHANNEL_ID = "vpn_core_channel"
        private const val NOTIFICATION_ID = 4102

        @Volatile
        var isBlocked: Boolean = false
            private set

        @Volatile
        var isPrepared: Boolean = false
            private set
    }
}
