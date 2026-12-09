package com.shadow.assistant.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.TextUtils

/**
 * Opens Android's own settings screens for the Accessibility permission. No website is ever opened.
 */
object AccessibilityHelper {

    /** Straight to Android's Accessibility settings list. Returns false if the phone refuses. */
    fun openAccessibilitySettings(ctx: Context): Boolean = start(
        ctx, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    )

    /** SHADOW's App info page, where "Allow restricted settings" lives (⋮ menu). */
    fun openAppInfo(ctx: Context): Boolean = start(
        ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
    )

    /**
     * Android 13+ blocks Accessibility for apps installed outside the Play Store until
     * "Allow restricted settings" is switched on in App info.
     */
    fun mayBeRestricted(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val installer = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(ctx.packageName)
            }
        } catch (e: Exception) {
            null
        }
        // Play Store (and the system package installer on some ROMs) are not restricted.
        return installer != "com.android.vending"
    }

    /** True when SHADOW is switched on in Accessibility settings (works even before the service connects). */
    fun isEnabledInSettings(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val cn = ComponentName(ctx, ShadowAccessibilityService::class.java)
        val full = cn.flattenToString()
        val short = cn.flattenToShortString()
        val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(enabled) }
        while (splitter.hasNext()) {
            val item = splitter.next()
            if (item.equals(full, ignoreCase = true) || item.equals(short, ignoreCase = true)) return true
        }
        return false
    }

    private fun start(ctx: Context, intent: Intent): Boolean = try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
    }
}
