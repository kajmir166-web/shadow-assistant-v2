package com.shadow.assistant.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.shadow.assistant.data.SettingsStore
import com.shadow.assistant.device.DeviceController
import com.shadow.assistant.memory.MemoryStore
import com.shadow.assistant.service.ShadowAccessibilityService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

sealed class CommandResult {
    data class Handled(val reply: String) : CommandResult()
    /** The user asked SHADOW to write an app / website / script: handled by the Code Builder flow. */
    data class BuildCode(val request: String) : CommandResult()
    object NotACommand : CommandResult()
}

/**
 * Turns parsed [Action]s into real phone actions. Contacts and apps are resolved dynamically; every external
 * intent is wrapped so the user always gets a clear Bengali/English status instead of a silent failure.
 */
class CommandRouter(private val ctx: Context, private val settings: SettingsStore) {

    private val ic = RegexOption.IGNORE_CASE

    private class Pending(val hits: List<ContactHit>, val allowNoNumber: Boolean, val then: suspend (ContactTarget) -> String)

    /**
     * Shared by every router instance (chat UI and the background wake-word service), so "him / ওকে" and a pending
     * "which contact?" question behave the same wherever the next command comes from.
     */
    private companion object {
        @Volatile var lastContact: ContactTarget? = null
        @Volatile var pending: Pending? = null
    }

    private val tapXY = Regex("""^tap\s+(\d{1,4})\s+(\d{1,4})$""", ic)
    private val clickEn = Regex("""^(?:click|tap|press)\s+(?:on\s+)?(.+)$""", ic)
    private val clickBn = Regex("""^(.+?)\s*(?:এ|তে)?\s*ক্লিক\s*করো$""")
    private val typeEn = Regex("""^type\s+(.+)$""", ic)
    private val shareEn = Regex("""^(?:share|send)\s+(.+)$""", ic)
    private val shareBn = Regex("""^(.+)\s+শেয়ার করো$""")
    private val infoEn = Regex("""^(?:app info|application info)(?:\s+(.+))?$""", ic)
    private val settingsEn = Regex("""^(?:open\s+)?settings$""", ic)
    private val settingsPageEn = Regex("""^(?:open\s+)?(wi-?fi|bluetooth|battery|display|sound|location|accessibility|storage|apps?)\s+settings$""", ic)
    private val settingsPageBn = Regex("""^(ওয়াই-?ফাই|ব্লুটুথ|ব্যাটারি|ডিসপ্লে|সাউন্ড|লোকেশন|স্টোরেজ)\s*(?:সেটিংস\s*)?(?:খোলো|খুলো|খুলে দাও)$""")

    private val needAccessibility =
        "এটার জন্য Accessibility সার্ভিস লাগবে। ⚙ Settings → Accessibility → Grant দিয়ে SHADOW চালু করুন।\n" +
            "I need the Accessibility service for that. (Sideloaded app blocked? Use “Allow restricted settings” in ⚙.)"

    private fun String.hasAny(vararg keys: String) = keys.any { this.contains(it) }

    suspend fun tryHandle(input: String): CommandResult {
        return try {
            handle(input)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            CommandResult.Handled("অনুমতি (permission) পাওয়া যায়নি: ${e.message ?: "প্রয়োজনীয় permission দিন"}। ⚙ Settings থেকে দিন।")
        } catch (e: Exception) {
            CommandResult.Handled("⚠ কমান্ডটি চালানো যায়নি: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private suspend fun handle(input: String): CommandResult {
        val t = CommandParser.clean(input)
        val lower = t.lowercase()
        if (t.isEmpty()) return CommandResult.NotACommand

        // 0) Answer to "which contact did you mean?"
        pending?.let { p ->
            pending = null
            val idx = pickIndex(t, p.hits)
            if (idx != null) return CommandResult.Handled(runWith(p.hits[idx], p.then, p.allowNoNumber))
        }

        // 1) Typed actions parsed dynamically from the sentence.
        val action = CommandParser.parse(t)
        when (action) {
            is Action.BuildCode -> return CommandResult.BuildCode(action.request)
            is Action.SearchYoutube -> return CommandResult.Handled(searchYoutube(action))
            is Action.MakeCall -> return CommandResult.Handled(withContact(action.who, whatsappRows = action.whatsapp) { c ->
                if (action.whatsapp) WhatsAppAction.call(ctx, c.number, c.name, action.video)
                else PhoneActions.call(ctx, c.number, c.name)
            })
            is Action.SendMessage -> return CommandResult.Handled(withContact(action.who) { c -> deliver(c, action.text, action.channel) })
            is Action.OpenChat -> return CommandResult.Handled(withContact(action.who) { c -> deliver(c, null, action.channel) })
            is FlashlightAction -> return CommandResult.Handled(DeviceController.flashlight(ctx, action.on))
            is VolumeAction -> return CommandResult.Handled(DeviceController.volume(ctx, action.stream, action.level, action.step))
            is BrightnessAction -> return CommandResult.Handled(DeviceController.brightness(ctx, action.level, action.step))
            is DeviceInfoAction -> return CommandResult.Handled(DeviceController.info(ctx, action.kind))
            is SystemUiAction -> return CommandResult.Handled(systemUi(action.kind))
            is RememberAction -> return CommandResult.Handled(remember(action.text))
            ListMemoryAction -> return CommandResult.Handled(listMemory())
            is Action.OpenApp, null -> Unit
        }

        // 2) Android settings pages, share, app info (Intent based: no Accessibility needed).
        settingsPageEn.matchEntire(t)?.let { return CommandResult.Handled(openSettingsPage(it.groupValues[1].lowercase())) }
        settingsPageBn.matchEntire(t)?.let { return CommandResult.Handled(openSettingsPage(it.groupValues[1])) }
        if (settingsEn.matches(t) || lower in setOf("সেটিংস খোলো", "সেটিংস খুলে দাও", "settings kholo")) {
            return CommandResult.Handled(openIntent(Intent(Settings.ACTION_SETTINGS), "Android Settings"))
        }
        val infoMatch = infoEn.matchEntire(t)
        if (infoMatch != null || lower == "অ্যাপ ইনফো" || lower == "অ্যাপের তথ্য") {
            val app = infoMatch?.groupValues?.getOrNull(1).orEmpty().trim()
            val pkg = if (app.isBlank() || app.equals("shadow", true)) ctx.packageName else AppLauncher.findPackage(ctx, app)
            if (pkg != null) return CommandResult.Handled(openIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")), "App info"))
            return CommandResult.Handled("ওই অ্যাপটি খুঁজে পাওয়া যায়নি।")
        }
        (shareEn.matchEntire(t) ?: shareBn.matchEntire(t))?.let { m ->
            val payload = m.groupValues[1].trim()
            val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, payload)
            return CommandResult.Handled(openIntent(Intent.createChooser(intent, "SHADOW দিয়ে Share করুন"), "Share sheet"))
        }
        if (lower in setOf("home", "হোম স্ক্রিন", "হোমে যাও")) {
            return CommandResult.Handled(openIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), "Home screen"))
        }

        // 3) Screen / UI automation (requires Accessibility).
        val svc = ShadowAccessibilityService.instance
        if (lower.hasAny("read screen", "read the screen", "what's on my screen", "what is on my screen", "স্ক্রিন পড়", "স্ক্রিনে কী")) {
            svc ?: return CommandResult.Handled(needAccessibility)
            val text = svc.readScreen()
            return CommandResult.Handled(if (text.isBlank()) "এই স্ক্রিনে পড়ার মতো লেখা পাইনি।" else "স্ক্রিনে যা দেখছি:\n$text")
        }
        if (lower in setOf("go back", "back", "পিছনে যাও", "ব্যাক করো")) {
            svc ?: return CommandResult.Handled(needAccessibility)
            svc.back(); return CommandResult.Handled("পিছনে যাচ্ছি।")
        }
        if (lower in setOf("go home", "home screen", "হোমে যাও")) {
            svc ?: return CommandResult.Handled(needAccessibility)
            svc.home(); return CommandResult.Handled("হোমে যাচ্ছি।")
        }
        if (lower == "scroll down" || lower == "scroll up") {
            svc ?: return CommandResult.Handled(needAccessibility)
            return CommandResult.Handled(if (svc.scroll(lower == "scroll down")) "স্ক্রল করেছি।" else "স্ক্রল করার কিছু পাইনি।")
        }
        tapXY.matchEntire(t)?.let { m ->
            svc ?: return CommandResult.Handled(needAccessibility)
            return CommandResult.Handled(if (svc.tap(m.groupValues[1].toFloat(), m.groupValues[2].toFloat())) "ট্যাপ করেছি।" else "ট্যাপ কাজ করেনি।")
        }
        typeEn.matchEntire(t)?.let { m ->
            svc ?: return CommandResult.Handled(needAccessibility)
            return CommandResult.Handled(if (svc.typeText(m.groupValues[1])) "লিখে দিয়েছি।" else "লেখার মতো ফিল্ড পাইনি।")
        }
        val clickTarget = (clickEn.matchEntire(t) ?: clickBn.matchEntire(t))?.groupValues?.get(1)?.trim()
        if (clickTarget != null) {
            svc ?: return CommandResult.Handled(needAccessibility)
            return CommandResult.Handled(if (svc.clickByText(clickTarget)) "\"$clickTarget\" চেপেছি।" else "স্ক্রিনে \"$clickTarget\" পাইনি।")
        }

        // 4) Open any installed app by (fuzzy) label.
        if (action is Action.OpenApp) {
            val res = AppLauncher.launch(ctx, action.name)
            if (res != null) {
                val base = ActivityStarter.explain(res.result, res.label) ?: "${res.label} খুলছি…"
                val extra = action.leftover?.let { "\nকিন্তু \"$it\" অংশটা কী করতে হবে বুঝিনি — আলাদা করে বলুন।" } ?: ""
                return CommandResult.Handled(base + extra)
            }
            // "<unknown words> খুলে …" is probably just a normal sentence: let the AI answer it.
            if (action.strict) return CommandResult.NotACommand
            // Short "open X" that matches no app: say so. Long sentences ("open a bank account") go to the AI.
            if (action.name.trim().split(Regex("""\s+""")).size <= 3) {
                return CommandResult.Handled("\"${action.name}\" নামে কোনো অ্যাপ এই ফোনে খুঁজে পাইনি।\nNo installed app matches \"${action.name}\".")
            }
        }
        return CommandResult.NotACommand
    }

    // ------------------------------------------------------------------ system UI / memory

    private fun systemUi(kind: String): String {
        val svc = ShadowAccessibilityService.instance ?: return needAccessibility
        val (ok, done) = when (kind) {
            "notifications" -> svc.openNotifications() to "নোটিফিকেশন প্যানেল খুলছি।"
            "quick_settings" -> svc.openQuickSettings() to "Quick Settings খুলছি।"
            "recents" -> svc.openRecents() to "Recent apps খুলছি।"
            "lock" -> svc.lockScreen() to "স্ক্রিন লক করছি।"
            "swipe_up" -> svc.swipe("up") to "সোয়াইপ আপ।"
            "swipe_down" -> svc.swipe("down") to "সোয়াইপ ডাউন।"
            "swipe_left" -> svc.swipe("left") to "সোয়াইপ বাঁয়ে।"
            "swipe_right" -> svc.swipe("right") to "সোয়াইপ ডানে।"
            else -> false to ""
        }
        return when {
            ok -> done
            kind == "lock" -> "এই Android ভার্সনে (৯-এর নিচে) বা এই ফোনে স্ক্রিন লক অ্যাকশন সমর্থিত নয়।"
            else -> "অ্যাকশনটি কাজ করেনি — Accessibility চালু আছে কিনা দেখুন।"
        }
    }

    private fun remember(text: String): String {
        if (!settings.memoryEnabled) return "Memory বন্ধ আছে। ⚙ Settings → Memory থেকে চালু করুন।"
        val item = MemoryStore(ctx).add(text)
            ?: return "মনে রাখা যায়নি (খালি লেখা বা মেমোরি ভর্তি)।"
        return "মনে রাখলাম: \"${item.text}\"। ⚙ Settings → Memory থেকে দেখতে/মুছতে পারবেন।"
    }

    private fun listMemory(): String {
        if (!settings.memoryEnabled) return "Memory বন্ধ আছে।"
        val items = MemoryStore(ctx).all()
        if (items.isEmpty()) return "আমি এখনও তোমার সম্পর্কে কিছু মনে রাখিনি।"
        return "যা মনে রেখেছি:\n" + items.takeLast(15).joinToString("\n") { "• ${it.text}" }
    }

    // ------------------------------------------------------------------ contacts

    private val numericRe = Regex("""^\+?[0-9][0-9\s\-]*$""")

    private suspend fun withContact(
        who: String,
        whatsappRows: Boolean = false,
        run: suspend (ContactTarget) -> String
    ): String {
        val name = who.trim()
        if (CommandParser.isPronoun(name)) {
            val last = lastContact
                ?: return "কার কথা বলছেন? নামটা বলুন (যেমন: \"রহিমকে মেসেজ পাঠাও\")।\nWho do you mean? Please say the name."
            return run(last)
        }
        val asNumber = Fuzzy.toLatinDigits(name).trim()
        if (numericRe.matches(asNumber)) return withNumber(asNumber, run)

        if (!ContactResolver.hasPermission(ctx)) {
            return "\"$name\" খুঁজতে Contacts permission লাগবে। ⚙ Settings → Contacts → Grant দিন, অথবা পুরো নম্বর বলুন।"
        }
        var hits = ContactResolver.find(ctx, name)
        if (hits.isEmpty() && whatsappRows) hits = ContactResolver.findWhatsApp(ctx, name)
        if (hits.isEmpty()) {
            val n = ContactResolver.loadedCount()
            return "\"$name\" নামে কোনো কন্টাক্ট পাইনি।\n" + if (n == 0) {
                "⚠ SHADOW আপনার ফোনে নম্বরসহ কোনো কন্টাক্টই দেখতে পাচ্ছে না। Contacts permission আছে কিনা দেখুন, আর কন্টাক্টগুলো " +
                    "মূল প্রোফাইলে (ডুয়াল অ্যাপ/ওয়ার্ক প্রোফাইলে নয়) সেভ আছে কিনা দেখুন।"
            } else {
                "ফোনে নম্বরসহ $n টি কন্টাক্ট স্ক্যান করেছি, কিন্তু নামটা মেলেনি। বানান বদলে, বা নাম্বারের শেষ কয়েকটা সংখ্যা বলে চেষ্টা করুন।\nNo contact matches \"$name\"."
            }
        }
        return chooseAmong(hits, whatsappRows, run)
    }

    /** "৪৯ ৫৯ নাম্বারে": a full number is dialled as is; a short one is matched against saved numbers. */
    private suspend fun withNumber(asNumber: String, run: suspend (ContactTarget) -> String): String {
        val plus = asNumber.startsWith("+")
        val digits = asNumber.filter { it.isDigit() }
        val full = digits.length >= 10 || (plus && digits.length >= 8)
        if (full) {
            val t = ContactTarget(asNumber, (if (plus) "+" else "") + digits)
            lastContact = t
            return run(t)
        }
        val canSearch = ContactResolver.hasPermission(ctx)
        val hits = if (canSearch) ContactResolver.findByNumber(ctx, digits) else emptyList()
        if (hits.isEmpty()) {
            if (digits.length >= 7) { // short-ish but plausible: dial it as typed
                val t = ContactTarget(digits, digits)
                lastContact = t
                return run(t)
            }
            return if (!canSearch) "নম্বরের অংশ ($digits) দিয়ে খুঁজতে Contacts permission লাগবে।"
            else "সেভ করা কোনো নম্বরের সাথে \"$digits\" মেলেনি। পুরো নম্বরটা বলুন।"
        }
        return chooseAmong(hits, false, run)
    }

    private suspend fun chooseAmong(hits: List<ContactHit>, allowNoNumber: Boolean, run: suspend (ContactTarget) -> String): String {
        val top = hits[0]
        val second = hits.getOrNull(1)
        val clear = second == null || top.score - second.score >= 15 || (top.score == 100 && second.score < 100)
        if (!clear) {
            val options = hits.take(5)
            pending = Pending(options, allowNoNumber, run)
            return "একাধিক কন্টাক্ট মিলেছে:\n" +
                options.mapIndexed { i, h -> "${i + 1}. ${h.name}" + (h.number?.let { " ($it)" } ?: "") }.joinToString("\n") +
                "\nকোনটা? নম্বর (১, ২…) বা পুরো নাম বলুন।"
        }
        return runWith(top, run, allowNoNumber)
    }

    private suspend fun runWith(hit: ContactHit, run: suspend (ContactTarget) -> String, allowNoNumber: Boolean = false): String {
        val target: ContactTarget = (if (hit.number != null) ContactTarget(hit.name, hit.number, hit.id) else ContactResolver.target(ctx, hit))
            ?: if (allowNoNumber) ContactTarget(hit.name, "", hit.id) else return "${hit.name}-এর কোনো ফোন নম্বর সেভ করা নেই।"
        lastContact = target
        return run(target)
    }

    private fun pickIndex(text: String, hits: List<ContactHit>): Int? {
        val t = Fuzzy.toLatinDigits(text).trim().trimEnd('.', '।', '!')
        t.toIntOrNull()?.let { if (it in 1..hits.size) return it - 1 }
        val lower = t.lowercase()
        val ordinals = listOf(
            listOf("first", "1st", "প্রথম", "প্রথমটা", "১ম"),
            listOf("second", "2nd", "দ্বিতীয়", "দ্বিতীয়টা", "২য়"),
            listOf("third", "3rd", "তৃতীয়", "তৃতীয়টা", "৩য়")
        )
        ordinals.forEachIndexed { i, words -> if (i < hits.size && words.any { lower == it }) return i }
        val scores = hits.map { Fuzzy.score(t, it.name) }
        val best = scores.max()
        if (best >= 85 && scores.count { it == best } == 1) return scores.indexOf(best)
        return null
    }

    private suspend fun deliver(c: ContactTarget, text: String?, channel: Channel): String {
        val ch = when (channel) {
            Channel.AUTO -> if (WhatsAppAction.installedPackage(ctx) != null) Channel.WHATSAPP else Channel.SMS
            else -> channel
        }
        return if (ch == Channel.WHATSAPP) WhatsAppAction.openChat(ctx, settings, c.number, c.name, text)
        else PhoneActions.sms(ctx, c.number, c.name, text)
    }

    // ------------------------------------------------------------------ YouTube / settings / generic intents

    private suspend fun searchYoutube(a: Action.SearchYoutube): String {
        val q = a.query.trim()
        if (q.isEmpty()) {
            val res = AppLauncher.launch(ctx, "youtube") ?: return "YouTube অ্যাপ পাইনি।"
            return ActivityStarter.explain(res.result, "YouTube") ?: "YouTube খুলছি…"
        }
        var r = ActivityStarter.start(
            ctx, Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra("query", q), "YouTube"
        )
        if (r == StartResult.NOT_FOUND || r == StartResult.FAILED || r == StartResult.DENIED) {
            r = ActivityStarter.start(
                ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(q)}")), "YouTube"
            )
        }
        if (r != StartResult.LAUNCHED) return ActivityStarter.explain(r, "YouTube") ?: "YouTube খোলা যায়নি।"
        if (!a.play) return "YouTube-এ \"$q\" সার্চ করছি…"

        val svc = ShadowAccessibilityService.instance
            ?: return "YouTube-এ \"$q\" এর রেজাল্ট খুলেছি — ভিডিও বেছে চাপুন। (Accessibility চালু থাকলে প্রথম ভিডিও নিজেই চালাতে চেষ্টা করব।)"
        repeat(8) {
            delay(1000)
            if (svc.clickFirstByDescriptionContains("play video")) return "YouTube-এ \"$q\" চালাচ্ছি…"
        }
        return "\"$q\" এর রেজাল্ট খুলেছি, কিন্তু প্রথম ভিডিও চাপতে পারিনি — নিজে বেছে নিন।"
    }

    private fun openSettingsPage(key: String): String {
        val k = key.lowercase()
        val (action, label) = when {
            k.startsWith("wi") || k.contains("ওয়াই") -> Settings.ACTION_WIFI_SETTINGS to "Wi-Fi settings"
            k.contains("bluetooth") || k.contains("ব্লুটুথ") -> Settings.ACTION_BLUETOOTH_SETTINGS to "Bluetooth settings"
            k.contains("battery") || k.contains("ব্যাটারি") -> Settings.ACTION_BATTERY_SAVER_SETTINGS to "Battery settings"
            k.contains("display") || k.contains("ডিসপ্লে") -> Settings.ACTION_DISPLAY_SETTINGS to "Display settings"
            k.contains("sound") || k.contains("সাউন্ড") -> Settings.ACTION_SOUND_SETTINGS to "Sound settings"
            k.contains("location") || k.contains("লোকেশন") -> Settings.ACTION_LOCATION_SOURCE_SETTINGS to "Location settings"
            k.contains("accessibility") -> Settings.ACTION_ACCESSIBILITY_SETTINGS to "Accessibility settings"
            k.contains("storage") || k.contains("স্টোরেজ") -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS to "Storage settings"
            else -> Settings.ACTION_APPLICATION_SETTINGS to "Apps settings"
        }
        return openIntent(Intent(action), label)
    }

    private fun openIntent(intent: Intent, label: String): String =
        ActivityStarter.explain(ActivityStarter.start(ctx, intent, label), label) ?: "$label খুলছি…"
}
