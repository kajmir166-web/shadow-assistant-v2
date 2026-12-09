package com.shadow.assistant.actions

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat

/** Process-wide flags the services consult (set by MainActivity / live mode). */
object AppState {
    /** True while SHADOW's activity is visible. */
    @Volatile var foreground = false
    /** True while Live mode (or another feature) owns the microphone. */
    @Volatile var micBusy = false
}

enum class StartResult { LAUNCHED, NOTIFIED, BLOCKED, NOT_FOUND, DENIED, FAILED }

/**
 * Starts activities safely. From the background Android 10+ silently drops startActivity() unless the app may
 * "display over other apps"; in that case we post a tap-to-open notification instead of failing silently.
 */
object ActivityStarter {
    private const val CHANNEL = "shadow_actions"

    fun start(ctx: Context, intent: Intent, label: String): StartResult {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val background = !AppState.foreground
        val mayLaunchFromBackground = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(ctx)
        if (background && !mayLaunchFromBackground) return postTapToOpen(ctx, intent, label)
        return try {
            ctx.startActivity(intent)
            StartResult.LAUNCHED
        } catch (e: android.content.ActivityNotFoundException) {
            StartResult.NOT_FOUND
        } catch (e: SecurityException) {
            StartResult.DENIED
        } catch (e: Exception) {
            StartResult.FAILED
        }
    }

    private fun postTapToOpen(ctx: Context, intent: Intent, label: String): StartResult {
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return StartResult.BLOCKED
        return try {
            nm.createNotificationChannel(
                NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName("SHADOW actions").build()
            )
            val pi = PendingIntent.getActivity(
                ctx, label.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("SHADOW")
                .setContentText("Tap to open $label")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            nm.notify(label.hashCode(), n)
            StartResult.NOTIFIED
        } catch (e: SecurityException) {
            StartResult.BLOCKED
        }
    }

    /** Bilingual explanation for a non-launched result, or null when the launch went through. */
    fun explain(r: StartResult, label: String): String? = when (r) {
        StartResult.LAUNCHED -> null
        StartResult.NOTIFIED -> "SHADOW এখন ব্যাকগ্রাউন্ডে, তাই Android সরাসরি $label খুলতে দেয়নি। নোটিফিকেশনে ট্যাপ করুন। " +
            "(⚙ → “Display over other apps” দিলে সরাসরি খুলবে।)"
        StartResult.BLOCKED -> "Android ব্যাকগ্রাউন্ড থেকে $label খুলতে দেয়নি। ⚙ Settings-এ “Display over other apps” চালু করুন, বা SHADOW খুলে আবার বলুন।"
        StartResult.NOT_FOUND -> "$label খোলার মতো কোনো অ্যাপ এই ফোনে নেই।"
        StartResult.DENIED -> "$label খুলতে অনুমতি পাওয়া যায়নি (permission denied)।"
        StartResult.FAILED -> "$label খোলা যায়নি।"
    }
}
