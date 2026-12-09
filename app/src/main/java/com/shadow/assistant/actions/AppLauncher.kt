package com.shadow.assistant.actions

import android.content.Context
import android.content.Intent

data class LaunchResult(val label: String, val result: StartResult)

/** Resolves any installed launchable app by label (fuzzy) via PackageManager. Aliases only help Bengali spellings. */
object AppLauncher {
    /** Bengali / alternate spellings -> English label fragments. Everything else is matched against real app labels. */
    private val aliases = mapOf(
        "হোয়াটসঅ্যাপ" to "whatsapp", "হোয়াটস অ্যাপ" to "whatsapp", "ফেসবুক" to "facebook", "ইউটিউব" to "youtube",
        "ক্রোম" to "chrome", "ক্যামেরা" to "camera", "সেটিংস" to "settings", "গ্যালারি" to "gallery",
        "ম্যাপস" to "maps", "ম্যাপ" to "maps", "জিমেইল" to "gmail", "মেসেঞ্জার" to "messenger",
        "টেলিগ্রাম" to "telegram", "ক্যালকুলেটর" to "calculator", "ইনস্টাগ্রাম" to "instagram",
        "টিকটক" to "tiktok", "স্ন্যাপচ্যাট" to "snapchat", "টুইটার" to "twitter", "এক্স" to "x",
        "ফটো" to "photos", "ফটোস" to "photos", "মিউজিক" to "music", "প্লে স্টোর" to "play store",
        "প্লেস্টোর" to "play store", "ফোন" to "phone", "ডায়ালার" to "phone", "মেসেজ" to "messages",
        "ক্যালেন্ডার" to "calendar", "ঘড়ি" to "clock", "ফাইল" to "files", "ফাইলস" to "files",
        "ড্রাইভ" to "drive", "জুম" to "zoom", "নেটফ্লিক্স" to "netflix", "স্পটিফাই" to "spotify",
        "লিংকডইন" to "linkedin", "পিন্টারেস্ট" to "pinterest", "ইমো" to "imo", "বিকাশ" to "bkash", "নগদ" to "nagad",
        "ব্রাউজার" to "browser", "নোট" to "notes", "নোটস" to "notes", "ক্লক" to "clock"
    )

    private data class AppInfo(val label: String, val pkg: String)

    private fun installed(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { AppInfo(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.pkg }
    }

    private fun cleanQuery(query: String): String {
        var q = Fuzzy.norm(query)
        q = q.removePrefix("the ").removeSuffix(" app").removeSuffix(" application").removeSuffix(" অ্যাপ").trim()
        return aliases[q] ?: q
    }

    private fun best(apps: List<AppInfo>, q: String): AppInfo? {
        if (q.isEmpty()) return null
        return apps.map { a ->
            val labelScore = Fuzzy.score(q, a.label)
            val pkgScore = if (q.length >= 4 && a.pkg.lowercase().contains(q.replace(" ", ""))) 62 else 0
            a to maxOf(labelScore, pkgScore)
        }.filter { it.second >= 62 }.maxByOrNull { it.second }?.first
    }

    fun findPackage(ctx: Context, query: String): String? = best(installed(ctx), cleanQuery(query))?.pkg

    /** Null when no installed app matches the name. */
    fun launch(ctx: Context, query: String): LaunchResult? {
        val q = cleanQuery(query)
        val match = best(installed(ctx), q) ?: return null
        val intent = ctx.packageManager.getLaunchIntentForPackage(match.pkg) ?: return null
        return LaunchResult(match.label, ActivityStarter.start(ctx, intent, match.label))
    }
}
