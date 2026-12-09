package com.shadow.assistant.actions

/** Device control, system UI and memory commands (extra [Action] types; same sealed hierarchy). */
data class FlashlightAction(val on: Boolean) : Action()
data class VolumeAction(val stream: String?, val level: Int?, val step: String?) : Action()
data class BrightnessAction(val level: Int?, val step: String?) : Action()
data class DeviceInfoAction(val kind: String) : Action()
data class SystemUiAction(val kind: String) : Action()
data class RememberAction(val text: String) : Action()
object ListMemoryAction : Action()

object DeviceParser {
    private val ic = RegexOption.IGNORE_CASE

    private val torchOn = Regex("""^(?:turn|switch)\s+on\s+(?:the\s+)?(?:flash\s*light|torch)$|^(?:flash\s*light|torch)\s+on$""", ic)
    private val torchOff = Regex("""^(?:turn|switch)\s+off\s+(?:the\s+)?(?:flash\s*light|torch)$|^(?:flash\s*light|torch)\s+off$""", ic)
    private val torchBn = Regex("""^(?:ফ্ল্যাশলাইট|ফ্ল্যাশ লাইট|টর্চলাইট|টর্চ লাইট|টর্চ)\s*(জ্বালাও|জ্বালিয়ে দাও|চালু করো|অন করো|বন্ধ করো|নিভাও|নিভিয়ে দাও|অফ করো)$""")
    private val torchBnOn = setOf("জ্বালাও", "জ্বালিয়ে দাও", "চালু করো", "অন করো")

    private val volSet = Regex("""^(?:set\s+)?(?:(media|music|ringtone|ring|alarm)\s+)?volume\s+(?:to\s+)?(\d{1,3})\s*(?:%|percent)?$""", ic)
    private val volStep = Regex("""^(?:(media|music|ringtone|ring|alarm)\s+)?volume\s+(up|down|max|mute|unmute)$""", ic)
    private val volStep2 = Regex("""^(increase|decrease|raise|lower|turn\s+up|turn\s+down)\s+(?:the\s+)?(?:(media|music|ringtone|ring|alarm)\s+)?volume$""", ic)
    private val volBn = Regex("""^(?:(মিডিয়া|রিংটোন|অ্যালার্ম)\s+)?ভলিউম\s*(বাড়াও|বাড়ান|কমাও|কমান|ফুল করো|মিউট করো|[0-9০-৯]{1,3})\s*(?:%|শতাংশ)?(?:\s*করো)?$""")

    private val brSet = Regex("""^(?:set\s+)?brightness\s+(?:to\s+)?(\d{1,3})\s*(?:%|percent)?$""", ic)
    private val brStep = Regex("""^brightness\s+(up|down|max|min)$""", ic)
    private val brStep2 = Regex("""^(increase|decrease)\s+(?:the\s+)?brightness$""", ic)
    private val brBn = Regex("""^ব্রাইটনেস\s*(বাড়াও|কমাও|ফুল করো|[0-9০-৯]{1,3})\s*(?:%|শতাংশ)?(?:\s*করো)?$""")

    private val infoEn = Regex("""^(?:what(?:'s|\s+is)\s+(?:my\s+|the\s+)?)?(battery|storage|network|wi-?fi|internet)(?:\s+(?:level|status|percentage|left|space|connection))?$""", ic)
    private val infoEn2 = Regex("""^how\s+much\s+(battery|storage)(?:\s+(?:do\s+i\s+have|is\s+left|left))?$""", ic)
    private val infoBn = Regex("""^(ব্যাটারি|চার্জ|স্টোরেজ|ইন্টারনেট|নেট|ওয়াইফাই)\s*(?:কত|কেমন|কতটুকু|কত আছে|কী অবস্থা)$""")

    private val sysEn = Regex("""^(?:open\s+|show\s+|pull\s+down\s+)?(?:the\s+)?(quick\s+settings|notification\s+panel|notifications?|recent\s+apps|recents)$""", ic)
    private val lockEn = Regex("""^lock\s+(?:the\s+)?(?:screen|phone|device)$""", ic)
    private val swipeEn = Regex("""^swipe\s+(up|down|left|right)$""", ic)
    private val sysBn = Regex("""^(নোটিফিকেশন|কুইক সেটিংস|রিসেন্ট অ্যাপস)\s*(?:প্যানেল\s*)?(?:খোলো|দেখাও)$""")
    private val lockBn = Regex("""^(?:স্ক্রিন|ফোন)\s*লক\s*করো$""")

    private val remEn = Regex("""^(?:remember|memorize)\s+(?:that\s+)?(.+)$""", ic)
    private val remBn1 = Regex("""^(?:মনে রাখো|মনে রেখো)\s*(?:যে\s+)?(.+)$""")
    private val remBn2 = Regex("""^(.+?)\s*(?:মনে রাখো|মনে রেখো)$""")
    private val listMem = Regex("""^(?:what do you (?:remember|know) about me|show (?:my )?memor(?:y|ies)|list (?:my )?memor(?:y|ies))$""", ic)
    private val listMemBn = Regex("""^(?:তুমি আমার সম্পর্কে কী জানো|আমার মেমোরি দেখাও|কী মনে রেখেছ)$""")

    private fun streamOf(s: String?): String? = when (s?.lowercase()) {
        null, "" -> null
        "media", "music", "মিডিয়া" -> "music"
        "ringtone", "ring", "রিংটোন" -> "ring"
        "alarm", "অ্যালার্ম" -> "alarm"
        else -> null
    }

    fun parse(t: String): Action? {
        if (torchOn.matches(t)) return FlashlightAction(true)
        if (torchOff.matches(t)) return FlashlightAction(false)
        torchBn.matchEntire(t)?.let { return FlashlightAction(it.groupValues[1] in torchBnOn) }

        volSet.matchEntire(t)?.let { return VolumeAction(streamOf(it.groupValues[1]), it.groupValues[2].toInt(), null) }
        volStep.matchEntire(t)?.let { return VolumeAction(streamOf(it.groupValues[1]), null, it.groupValues[2].lowercase()) }
        volStep2.matchEntire(t)?.let {
            val up = it.groupValues[1].lowercase().let { v -> v == "increase" || v == "raise" || v.startsWith("turn up") }
            return VolumeAction(streamOf(it.groupValues[2]), null, if (up) "up" else "down")
        }
        volBn.matchEntire(t)?.let { m ->
            val w = m.groupValues[2]
            val digits = Fuzzy.toLatinDigits(w)
            return when {
                digits.all { it.isDigit() } -> VolumeAction(streamOf(m.groupValues[1]), digits.toInt(), null)
                w == "বাড়াও" || w == "বাড়ান" -> VolumeAction(streamOf(m.groupValues[1]), null, "up")
                w == "কমাও" || w == "কমান" -> VolumeAction(streamOf(m.groupValues[1]), null, "down")
                w == "ফুল করো" -> VolumeAction(streamOf(m.groupValues[1]), null, "max")
                else -> VolumeAction(streamOf(m.groupValues[1]), null, "mute")
            }
        }

        brSet.matchEntire(t)?.let { return BrightnessAction(it.groupValues[1].toInt(), null) }
        brStep.matchEntire(t)?.let { return BrightnessAction(null, it.groupValues[1].lowercase()) }
        brStep2.matchEntire(t)?.let { return BrightnessAction(null, if (it.groupValues[1].equals("increase", true)) "up" else "down") }
        brBn.matchEntire(t)?.let { m ->
            val w = m.groupValues[1]
            val digits = Fuzzy.toLatinDigits(w)
            return when {
                digits.all { it.isDigit() } -> BrightnessAction(digits.toInt(), null)
                w == "বাড়াও" -> BrightnessAction(null, "up")
                w == "কমাও" -> BrightnessAction(null, "down")
                else -> BrightnessAction(null, "max")
            }
        }

        (infoEn.matchEntire(t) ?: infoEn2.matchEntire(t))?.let { return DeviceInfoAction(infoKind(it.groupValues[1])) }
        infoBn.matchEntire(t)?.let { return DeviceInfoAction(infoKind(it.groupValues[1])) }

        sysEn.matchEntire(t)?.let {
            val k = it.groupValues[1].lowercase()
            return SystemUiAction(when {
                k.startsWith("quick") -> "quick_settings"
                k.startsWith("recent") -> "recents"
                else -> "notifications"
            })
        }
        sysBn.matchEntire(t)?.let {
            return SystemUiAction(when (it.groupValues[1]) { "কুইক সেটিংস" -> "quick_settings"; "রিসেন্ট অ্যাপস" -> "recents"; else -> "notifications" })
        }
        if (lockEn.matches(t) || lockBn.matches(t)) return SystemUiAction("lock")
        swipeEn.matchEntire(t)?.let { return SystemUiAction("swipe_" + it.groupValues[1].lowercase()) }

        if (listMem.matches(t) || listMemBn.matches(t)) return ListMemoryAction
        (remEn.matchEntire(t) ?: remBn1.matchEntire(t) ?: remBn2.matchEntire(t))?.let { return RememberAction(it.groupValues[1].trim()) }
        return null
    }

    private fun infoKind(w: String): String = when (w.lowercase()) {
        "battery", "ব্যাটারি", "চার্জ" -> "battery"
        "storage", "স্টোরেজ" -> "storage"
        else -> "network"
    }
}
