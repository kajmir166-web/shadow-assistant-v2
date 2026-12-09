package com.shadow.assistant.actions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat

/** Normal phone calls and SMS via system intents. Every path reports a clear result. */
object PhoneActions {
    fun canCallDirectly(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    fun call(ctx: Context, number: String, name: String): String {
        val uri = Uri.parse("tel:${Uri.encode(number)}")
        if (canCallDirectly(ctx)) {
            val r = ActivityStarter.start(ctx, Intent(Intent.ACTION_CALL, uri), "Phone call")
            when (r) {
                StartResult.LAUNCHED -> return "$name-কে কল করছি…"
                StartResult.NOTIFIED, StartResult.BLOCKED -> return ActivityStarter.explain(r, "Phone") ?: ""
                else -> { /* SecurityException / not found: fall back to the dialer below */ }
            }
        }
        val r = ActivityStarter.start(ctx, Intent(Intent.ACTION_DIAL, uri), "Dialer")
        return if (r == StartResult.LAUNCHED) {
            "ডায়ালারে $name-এর নম্বর বসিয়েছি — কল বাটন চাপুন। (সরাসরি কলের জন্য ⚙ Settings → Phone calls permission দিন।)"
        } else ActivityStarter.explain(r, "Dialer") ?: "কল করা যায়নি।"
    }

    /** Opens the SMS composer pre-filled. Needs no SEND_SMS permission; the user taps Send. */
    fun sms(ctx: Context, number: String, name: String, body: String?): String {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(number)}"))
        if (!body.isNullOrBlank()) intent.putExtra("sms_body", body)
        val r = ActivityStarter.start(ctx, intent, "SMS")
        return if (r == StartResult.LAUNCHED) {
            if (body.isNullOrBlank()) "$name-এর SMS কম্পোজার খুলেছি।" else "$name-কে SMS তৈরি — Send চাপুন।"
        } else ActivityStarter.explain(r, "SMS app") ?: "SMS খোলা যায়নি।"
    }
}
