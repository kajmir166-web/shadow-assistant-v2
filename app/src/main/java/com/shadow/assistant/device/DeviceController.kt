package com.shadow.assistant.device

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import com.shadow.assistant.actions.ActivityStarter
import com.shadow.assistant.actions.StartResult
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Supported device controls and read-only status. Every function returns a Bengali/English status message. */
object DeviceController {

    fun flashlight(ctx: Context, on: Boolean): String {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = try {
            cm.cameraIdList.firstOrNull {
                val ch = cm.getCameraCharacteristics(it)
                ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
        } catch (e: Exception) { null } ?: return "এই ফোনে ফ্ল্যাশলাইট পাইনি।"
        return try {
            cm.setTorchMode(id, on)
            if (on) "ফ্ল্যাশলাইট জ্বালালাম।" else "ফ্ল্যাশলাইট নিভিয়েছি।"
        } catch (e: CameraAccessException) {
            "ক্যামেরা অন্য অ্যাপ ব্যবহার করছে, তাই ফ্ল্যাশলাইট চালানো যায়নি।"
        } catch (e: Exception) {
            "ফ্ল্যাশলাইট চালানো যায়নি: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** [stream]: music | ring | alarm (null = music). Either [level] (0-100) or [step] (up/down/max/mute/unmute). */
    fun volume(ctx: Context, stream: String?, level: Int?, step: String?): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val (type, label) = when (stream) {
            "ring" -> AudioManager.STREAM_RING to "রিংটোন"
            "alarm" -> AudioManager.STREAM_ALARM to "অ্যালার্ম"
            else -> AudioManager.STREAM_MUSIC to "মিডিয়া"
        }
        val maxV = am.getStreamMaxVolume(type)
        val cur = am.getStreamVolume(type)
        val jump = max(1, maxV / 10)
        val target = when {
            level != null -> (level.coerceIn(0, 100) * maxV / 100.0).roundToInt()
            step == "up" -> min(maxV, cur + jump)
            step == "down" -> max(0, cur - jump)
            step == "max" -> maxV
            step == "mute" -> 0
            step == "unmute" -> max(1, maxV / 2)
            else -> return "ভলিউম কত করব বুঝিনি।"
        }
        return try {
            am.setStreamVolume(type, target, AudioManager.FLAG_SHOW_UI)
            "$label ভলিউম এখন ${(target * 100.0 / maxV).roundToInt()}%।"
        } catch (e: SecurityException) {
            "Do Not Disturb চালু থাকায় Android $label ভলিউম বদলাতে দিল না।"
        }
    }

    /** Needs the "Modify system settings" permission; opens its screen if missing. */
    fun brightness(ctx: Context, percent: Int?, step: String?): String {
        if (!Settings.System.canWrite(ctx)) {
            val r = ActivityStarter.start(
                ctx, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}")), "Modify system settings"
            )
            return "ব্রাইটনেস বদলাতে “Modify system settings” অনুমতি লাগবে। " +
                if (r == StartResult.LAUNCHED) "সেটিংস খুলেছি — SHADOW চালু করে আবার বলুন।" else "⚙ Settings থেকে দিন।"
        }
        val cr = ctx.contentResolver
        val cur = try { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS) } catch (e: Exception) { 128 }
        val curPct = (cur * 100 / 255.0).roundToInt()
        val target = when {
            percent != null -> percent
            step == "up" -> curPct + 20
            step == "down" -> curPct - 20
            step == "max" -> 100
            step == "min" -> 1
            else -> return "ব্রাইটনেস কত করব বুঝিনি।"
        }.coerceIn(1, 100)
        return try {
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, max(1, target * 255 / 100))
            "ব্রাইটনেস $target% করেছি।"
        } catch (e: SecurityException) {
            "ব্রাইটনেস বদলানো যায়নি — Modify system settings অনুমতি দিন।"
        }
    }

    fun info(ctx: Context, kind: String): String = when (kind) {
        "battery" -> battery(ctx)
        "storage" -> storage()
        else -> network(ctx)
    }

    private fun battery(ctx: Context): String {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val st = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = st?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return "ব্যাটারি $pct%" + if (charging) " (চার্জ হচ্ছে)" else ""
    }

    private fun storage(): String {
        val s = StatFs(Environment.getDataDirectory().path)
        val gb = 1024.0 * 1024 * 1024
        val free = s.availableBytes / gb
        val total = s.totalBytes / gb
        return "স্টোরেজ: %.1f GB ফাঁকা, মোট %.1f GB।".format(free, total)
    }

    private fun network(ctx: Context): String {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val wifiOn = try {
            (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled
        } catch (e: Exception) { null }
        val link = when {
            caps == null -> "কোনো ইন্টারনেট সংযোগ নেই"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi দিয়ে সংযুক্ত"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "মোবাইল ডেটা দিয়ে সংযুক্ত"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ইথারনেট দিয়ে সংযুক্ত"
            else -> "সংযুক্ত"
        }
        val net = if (caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) " (ইন্টারনেট যাচাই হয়নি)" else ""
        return "$link$net।" + when (wifiOn) { true -> " Wi-Fi চালু আছে।"; false -> " Wi-Fi বন্ধ।"; null -> "" }
    }
}
