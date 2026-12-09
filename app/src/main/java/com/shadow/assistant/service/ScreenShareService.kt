package com.shadow.assistant.service

import android.app.Activity
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream

/** Latest captured screen frame, shared with the chat pipeline. Frames are processed on a background thread. */
object ScreenShare {
    @Volatile var active = false
    @Volatile private var latest: Bitmap? = null
    /** Always invoked on the main thread. */
    @Volatile var onStateChanged: ((Boolean) -> Unit)? = null

    @Synchronized fun setFrame(b: Bitmap) {
        val old = latest
        latest = b
        if (old != null && old !== b) old.recycle()
    }

    @Synchronized fun clear() {
        latest?.recycle()
        latest = null
    }

    /** JPEG (max 1024 px on the long side) as base64, or null when no frame has arrived yet. Call off the main thread. */
    @Synchronized fun captureJpegBase64(): String? {
        val src = latest ?: return null
        val scale = 1024f / maxOf(src.width, src.height)
        val bmp = if (scale < 1f) Bitmap.createScaledBitmap(src, (src.width * scale).toInt(), (src.height * scale).toInt(), true) else src
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 60, out)
        if (bmp !== src) bmp.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}

/**
 * Holds the MediaProjection while screen sharing is on. Required on Android 14+: a foreground service of type
 * mediaProjection must be running before the projection is created. The microphone type is added when the mic
 * permission is granted so Live voice keeps working while the user is in another app.
 */
class ScreenShareService : Service() {

    companion object {
        const val EXTRA_CODE = "result_code"
        const val EXTRA_DATA = "result_data"
        const val ACTION_STOP = "com.shadow.assistant.SHARE_STOP"
        private const val CHANNEL = "shadow_share"
        private const val NOTIF_ID = 4102

        fun start(ctx: Context, resultCode: Int, data: Intent) {
            val i = Intent(ctx, ScreenShareService::class.java).putExtra(EXTRA_CODE, resultCode).putExtra(EXTRA_DATA, data)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ScreenShareService::class.java))
        }
    }

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private val main = Handler(Looper.getMainLooper())
    private var lastFrameAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        if (code != Activity.RESULT_OK || data == null) { stopSelf(); return START_NOT_STICKY }

        val micOk = ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
            (if (micOk) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, notification(), type)
        } catch (e: Exception) {
            stopSelf(); return START_NOT_STICKY
        }
        try {
            beginCapture(code, data)
        } catch (e: Exception) {
            stopSelf(); return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    private fun beginCapture(code: Int, data: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("No projection")
        projection = p
        // Android 14 requires a callback before creating the VirtualDisplay; the user can also stop from the status bar.
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { main.post { stopSelf() } }
        }, main)

        val m = Resources.getSystem().displayMetrics
        val w = (m.widthPixels / 2).coerceAtLeast(240)
        val h = (m.heightPixels / 2).coerceAtLeast(240)
        val t = HandlerThread("shadow-frames").also { it.start() }
        thread = t
        val handler = Handler(t.looper)
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader = r
        r.setOnImageAvailableListener({ rd ->
            val img = try { rd.acquireLatestImage() } catch (e: Exception) { null } ?: return@setOnImageAvailableListener
            try {
                val now = SystemClock.elapsedRealtime()
                if (now - lastFrameAt < 800) return@setOnImageAvailableListener // ~1 fps is plenty for assistance
                lastFrameAt = now
                val plane = img.planes[0]
                val rowPadding = plane.rowStride - plane.pixelStride * img.width
                val full = Bitmap.createBitmap(img.width + rowPadding / plane.pixelStride, img.height, Bitmap.Config.ARGB_8888)
                full.copyPixelsFromBuffer(plane.buffer)
                val frame = Bitmap.createBitmap(full, 0, 0, img.width, img.height)
                if (frame !== full) full.recycle()
                ScreenShare.setFrame(frame)
            } catch (e: Exception) {
                // skip this frame
            } finally {
                img.close()
            }
        }, handler)

        display = p.createVirtualDisplay(
            "shadow-share", w, h, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler
        )
        ScreenShare.active = true
        main.post { ScreenShare.onStateChanged?.invoke(true) }
    }

    override fun onDestroy() {
        runCatching { display?.release() }
        runCatching { projection?.stop() }
        runCatching { reader?.close() }
        runCatching { thread?.quitSafely() }
        display = null; projection = null; reader = null; thread = null
        ScreenShare.active = false
        ScreenShare.clear()
        ScreenShare.onStateChanged?.invoke(false)
        super.onDestroy()
    }

    private fun notification(): android.app.Notification {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW).setName("SHADOW screen share").build()
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("SHADOW is sharing your screen")
            .setContentText("Live visual assistance is on")
            .addAction(0, "Stop sharing", stop)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}
