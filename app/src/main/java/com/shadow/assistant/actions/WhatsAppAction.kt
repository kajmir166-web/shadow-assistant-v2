package com.shadow.assistant.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import com.shadow.assistant.data.SettingsStore
import com.shadow.assistant.service.ShadowAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** WhatsApp helpers. Targets are resolved elsewhere (ContactResolver); nothing here knows any names. */
object WhatsAppAction {
    private val packages = listOf("com.whatsapp", "com.whatsapp.w4b")
    private const val MIME_VOICE = "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
    private const val MIME_VIDEO = "vnd.android.cursor.item/vnd.com.whatsapp.video.call"

    fun installedPackage(ctx: Context): String? = packages.firstOrNull {
        try { ctx.packageManager.getPackageInfo(it, 0); true } catch (e: Exception) { false }
    }

    /** Digits only; a Bangladeshi local number (01XXXXXXXXX) gets the 880 country code. */
    fun normalize(raw: String): String? {
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return null
        return if (digits.length == 11 && digits.startsWith("01")) "88$digits" else digits
    }

    /** Opens a chat; pre-fills [message] when given. Taps Send only if auto-send + Accessibility are on. */
    suspend fun openChat(ctx: Context, settings: SettingsStore, number: String, display: String, message: String?): String {
        val pkg = installedPackage(ctx) ?: return "WhatsApp এই ফোনে ইনস্টল করা নেই।"
        val n = normalize(number) ?: return "\"$display\"-এর নম্বর বুঝতে পারিনি।"
        val uri = if (message.isNullOrBlank()) "https://wa.me/$n" else "https://wa.me/$n?text=${Uri.encode(message)}"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg)
        val r = ActivityStarter.start(ctx, intent, "WhatsApp chat")
        if (r != StartResult.LAUNCHED) return ActivityStarter.explain(r, "WhatsApp") ?: "WhatsApp খোলা যায়নি।"

        if (message.isNullOrBlank()) return "$display-এর WhatsApp চ্যাট খুলেছি।"
        if (!settings.autoSend) return "WhatsApp-এ $display-কে লেখা মেসেজ তৈরি। ঠিক থাকলে Send চাপুন।"
        val svc = ShadowAccessibilityService.instance
            ?: return "মেসেজ তৈরি আছে। Accessibility বন্ধ, তাই নিজে Send চাপুন।"
        repeat(8) {
            delay(1000)
            if (svc.clickByDescription("Send")) return "$display-কে WhatsApp মেসেজ পাঠিয়েছি।"
        }
        return "মেসেজ তৈরি আছে, কিন্তু Send বাটন পাইনি — নিজে চাপুন।"
    }

    /**
     * Starts a WhatsApp voice/video call. Preferred route: the contact's WhatsApp "call" data row (opens the call
     * directly). Fallback: open the chat and tap the call icon through Accessibility.
     */
    suspend fun call(ctx: Context, number: String?, display: String, video: Boolean): String {
        val pkg = installedPackage(ctx) ?: return "WhatsApp এই ফোনে ইনস্টল করা নেই।"
        val kind = if (video) "ভিডিও কল" else "অডিও কল"
        val mime = if (video) MIME_VIDEO else MIME_VOICE

        if (ContactResolver.hasPermission(ctx)) {
            val rowId = withContext(Dispatchers.IO) { findCallRow(ctx, mime, number, display) }
            if (rowId != null) {
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse("content://com.android.contacts/data/$rowId"), mime)
                    .setPackage(pkg)
                val r = ActivityStarter.start(ctx, intent, "WhatsApp $kind")
                if (r == StartResult.LAUNCHED) return "$display-কে WhatsApp $kind করছি…"
                if (r == StartResult.NOTIFIED || r == StartResult.BLOCKED) return ActivityStarter.explain(r, "WhatsApp") ?: ""
                // otherwise fall through to the chat route
            }
        }

        val n = number?.let { normalize(it) } ?: return "$display-এর WhatsApp নম্বর পাইনি।"
        val chat = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$n")).setPackage(pkg)
        val r = ActivityStarter.start(ctx, chat, "WhatsApp chat")
        if (r != StartResult.LAUNCHED) return ActivityStarter.explain(r, "WhatsApp") ?: "WhatsApp খোলা যায়নি।"

        val svc = ShadowAccessibilityService.instance
            ?: return "$display-এর চ্যাট খুলেছি। উপরের ${if (video) "ভিডিও" else "ফোন"} আইকনে চাপ দিন (Accessibility চালু থাকলে আমি চাপতে পারি)।"
        val desc = if (video) "Video call" else "Voice call"
        repeat(7) {
            delay(1000)
            if (svc.clickByDescription(desc)) return "$display-কে WhatsApp $kind করছি… (কনফার্ম চাইলে Call চাপুন)"
        }
        return "চ্যাট খুলেছি, কিন্তু কল আইকন পাইনি — নিজে চাপুন।"
    }

    private fun findCallRow(ctx: Context, mime: String, number: String?, display: String): Long? {
        val data = ContactsContract.Data.CONTENT_URI
        fun query(sel: String, args: Array<String>): Long? = try {
            ctx.contentResolver.query(data, arrayOf(ContactsContract.Data._ID), sel, args, null)?.use {
                if (it.moveToFirst()) it.getLong(0) else null
            }
        } catch (e: SecurityException) { null } catch (e: Exception) { null }

        val digits = number?.filter { it.isDigit() }.orEmpty()
        if (digits.length >= 7) {
            query("${ContactsContract.Data.MIMETYPE}=? AND ${ContactsContract.Data.DATA1} LIKE ?", arrayOf(mime, "%${digits.takeLast(10)}%"))
                ?.let { return it }
        }
        return query("${ContactsContract.Data.MIMETYPE}=? AND ${ContactsContract.Data.DISPLAY_NAME} LIKE ?", arrayOf(mime, "%$display%"))
    }
}
