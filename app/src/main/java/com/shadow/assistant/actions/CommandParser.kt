package com.shadow.assistant.actions

enum class Channel { AUTO, WHATSAPP, SMS }

/** Typed actions produced from free-form Bengali / English commands. Parameters are extracted, never hardcoded. */
sealed class Action {
    /** [leftover]: part of a compound command we could not interpret. [strict]: only claim the command if the app exists. */
    data class OpenApp(val name: String, val leftover: String? = null, val strict: Boolean = false) : Action()
    data class SearchYoutube(val query: String, val play: Boolean) : Action()
    data class MakeCall(val who: String, val whatsapp: Boolean, val video: Boolean) : Action()
    data class SendMessage(val who: String, val text: String?, val channel: Channel) : Action()
    data class OpenChat(val who: String, val channel: Channel) : Action()
    data class BuildCode(val request: String) : Action()
}

object CommandParser {
    private val ic = RegexOption.IGNORE_CASE

    private val wakePrefix = Regex("""^(?:hey\s+|ok\s+|okay\s+)?(?:shadow|শ্যাডো)[\s,:\-]+""", ic)
    private val politePrefix = Regex("""^(?:please|pls|plz|দয়া করে|প্লিজ)\s+""", ic)
    private val trailing = Regex("""[\s।.!?,]+$""")

    fun clean(input: String): String {
        var t = input.trim()
        t = wakePrefix.replace(t, "")
        t = politePrefix.replace(t, "")
        return trailing.replace(t, "").trim()
    }

    fun parse(input: String): Action? {
        val t = clean(input)
        if (t.isEmpty()) return null
        return parseBuild(t) ?: DeviceParser.parse(t) ?: parseCompound(t) ?: parseYoutube(t) ?: parseCall(t) ?: parseMessage(t) ?: parseChat(t) ?: parseOpen(t)
    }

    // ------------------------------------------------------------------ code / project builder

    private val buildVerbEn = Regex(
        """^(?:can you |could you |i want you to |i want to |help me |i need you to )?(?:build|make|create|code|develop|generate|write|design)\b(.*)$""", ic
    )
    private val projectNoun = Regex(
        """\b(?:web\s*site|web\s*page|webpage|landing\s*page|portfolio|app|application|game|software|program|script|bot|api|calculator|todo|to-do|dashboard)\b""", ic
    )
    private val bnNoun = Regex("ওয়েবসাইট|ওয়েব সাইট|ওয়েবপেজ|ল্যান্ডিং পেজ|অ্যাপ্লিকেশন|অ্যাপ|এপ |গেম|সফটওয়্যার|প্রোগ্রাম|স্ক্রিপ্ট|পোর্টফোলিও|কোড")
    private val bnBuildVerb = Regex("বানাও|বানিয়ে দাও|বানিয়ে দিন|বানান|তৈরি করো|তৈরি কর|তৈরি করে দাও|লিখে দাও|লিখো|কোড করো|ডেভেলপ করো|ডিজাইন করো")

    private val appWords = Regex("হোয়াটস\\s?অ্যাপ\\S*|ইউটিউব\\S*|whats\\s*app|youtube", RegexOption.IGNORE_CASE)

    private fun parseBuild(t: String): Action? {
        buildVerbEn.matchEntire(t)?.let { m ->
            if (projectNoun.containsMatchIn(m.groupValues[1])) return Action.BuildCode(t)
        }
        val stripped = appWords.replace(t, " ")
        if (bnNoun.containsMatchIn("$stripped ") && bnBuildVerb.containsMatchIn(stripped)) return Action.BuildCode(t)
        return null
    }

    // ------------------------------------------------------------------ YouTube

    private val ytEn1 = Regex(
        """^(?:(play|search|find|watch|show|listen\s+to)\s+)(?:for\s+)?(.+?)\s+(?:on|in|at|from)?\s*(?:the\s+)?youtube(?:\s+app)?$""", ic
    )
    private val ytEn2 = Regex("""^(?:open\s+)?youtube\s+(?:and\s+)?(search|play)\s+(?:for\s+)?(.+)$""", ic)
    private val ytEn3 = Regex("""^search\s+youtube\s+for\s+(.+)$""", ic)
    private val ytEnPlain = Regex("""^play\s+(.+)$""", ic)
    private val ytBn1 = Regex(
        """^(?:ইউটিউবে|ইউটিউব এ|ইউটিউব-এ|youtube)\s+(.+?)\s*(সার্চ করো|খোঁজো|খুঁজো|চালাও|বাজাও|প্লে করো|দেখাও|শোনাও|চালু করো|দাও)$""", ic
    )
    private val ytBn2 = Regex(
        """^(.+?)\s+(?:ইউটিউবে|ইউটিউব এ|ইউটিউব-এ)\s*(সার্চ করো|খোঁজো|খুঁজো|চালাও|বাজাও|প্লে করো|দেখাও|শোনাও|চালু করো|দাও)$"""
    )
    private val ytBn3 = Regex("""^(.+?)\s*(?:গানটা|গানটি|গান|ভিডিওটা|ভিডিও)\s*(চালাও|বাজাও|শোনাও|দেখাও|প্লে করো|ছাড়ো|ছাড়|চালিয়ে দাও)$""")
    private val bnPlayVerbs = setOf("চালাও", "বাজাও", "প্লে করো", "শোনাও", "দেখাও", "চালু করো")

    private fun parseYoutube(t: String): Action? {
        ytEn1.matchEntire(t)?.let { m ->
            val verb = m.groupValues[1].lowercase()
            return Action.SearchYoutube(m.groupValues[2].trim(), play = verb.startsWith("play") || verb.startsWith("watch") || verb.startsWith("listen"))
        }
        ytEn2.matchEntire(t)?.let { m -> return Action.SearchYoutube(m.groupValues[2].trim(), m.groupValues[1].equals("play", true)) }
        ytEn3.matchEntire(t)?.let { m -> return Action.SearchYoutube(m.groupValues[1].trim(), false) }
        ytBn1.matchEntire(t)?.let { m -> return Action.SearchYoutube(m.groupValues[1].trim(), m.groupValues[2] in bnPlayVerbs) }
        ytBn2.matchEntire(t)?.let { m -> return Action.SearchYoutube(m.groupValues[1].trim(), m.groupValues[2] in bnPlayVerbs) }
        ytBn3.matchEntire(t)?.let { m ->
            // "একটা গান ছাড়ো" has no title: fall back to a generic music search.
            val q = tidyQuery(m.groupValues[1]).replace(fillerWords, " ").trim().ifEmpty { "trending songs" }
            return Action.SearchYoutube(q, true)
        }
        // "play <something>" with no app named: treat as a YouTube play request.
        ytEnPlain.matchEntire(t)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotEmpty() && !q.equals("music", true)) return Action.SearchYoutube(q, true)
        }
        return null
    }

    // ------------------------------------------------------------------ calls

    private val callEn = Regex(
        """^(?:make\s+a\s+)?((?:(?:whats\s*app|video|voice|audio)\s+)*)(?:call|phone|ring|dial)\s+(?:to\s+)?(.+)$""", ic
    )
    private val callViaEn = Regex("""\s+(?:on|via|using|through|by|with)\s+(whats\s*app|phone|mobile|video|normal call)$""", ic)
    /** Colloquial Bengali call verbs: ফোন কর / কল দাও / ফোন দ্যাও / ডায়াল করো / কল লাগাও ... */
    private val callVerbBn = """(?:ফোন|কল|ডায়াল|রিং)\s*(?:করো|কর|করুন|করেন|দাও|দ্যাও|দে|দিন|দেন|লাগাও|লাগান|লাগা)"""
    private val callBn1 = Regex(
        """^(.+?)\s*(?:কে|রে)?\s*(হোয়াটস\s?অ্যাপে?\s*)?(ভিডিও\s*|অডিও\s*|ভয়েস\s*)?$callVerbBn$"""
    )
    private val callBn2 = Regex(
        """^(হোয়াটস\s?অ্যাপে?\s*)?(ভিডিও\s*|অডিও\s*|ভয়েস\s*)?$callVerbBn\s+(.+?)\s*(?:কে|রে)?$"""
    )
    /** "৪৯ ৫৯ নাম্বারে" -> "৪৯ ৫৯" */
    private val numMarker = Regex("""\s*(?:এই\s+)?(?:নাম্বারের|নম্বরের|নাম্বারে|নম্বরে|নাম্বার|নম্বর|numbers?|no\.?)\s*$""", ic)
    private fun cleanWho(w: String): String = numMarker.replace(w.trim(), "").trim().removePrefix("এই").trim()

    /** Removed up-front: otherwise "নাম্বারে" loses its "রে" to the case-suffix and the name becomes "…নাম্বা". */
    private val numWord = Regex("""\s*(?:নাম্বারের|নম্বরের|নাম্বারে|নম্বরে|নাম্বার|নম্বর)(?=\s|$)""")

    private fun parseCall(input: String): Action? {
        val t = numWord.replace(input, " ").replace(Regex("""\s+"""), " ").trim()
        callEn.matchEntire(t)?.let { m ->
            val mods = m.groupValues[1].lowercase()
            var who = m.groupValues[2].trim()
            var wa = mods.contains("whats")
            var video = mods.contains("video")
            callViaEn.find(who)?.let { v ->
                val via = v.groupValues[1].lowercase()
                if (via.startsWith("whats")) wa = true
                if (via == "video") { video = true; wa = true }
                who = who.removeRange(v.range).trim()
            }
            who = cleanWho(who)
            if (who.isNotEmpty()) return Action.MakeCall(who, wa || video, video)
        }
        callBn1.matchEntire(t)?.let { m ->
            val who = cleanWho(m.groupValues[1])
            val video = m.groupValues[3].contains("ভিডিও")
            val wa = m.groupValues[2].isNotBlank() || video
            if (who.isNotEmpty()) return Action.MakeCall(who, wa, video)
        }
        callBn2.matchEntire(t)?.let { m ->
            val video = m.groupValues[2].contains("ভিডিও")
            val wa = m.groupValues[1].isNotBlank() || video
            val who = cleanWho(m.groupValues[3])
            if (who.isNotEmpty()) return Action.MakeCall(who, wa, video)
        }
        return null
    }

    // ------------------------------------------------------------------ messages / chat

    private val msgEn = Regex(
        """^(?:send\s+)?(?:a\s+)?(?:(whats\s*app|sms|text)\s+)?(?:message|msg|text)\s+(?:to\s+)?(.+)$""", ic
    )
    private val msgEn2 = Regex("""^(whats\s*app|text|message|sms)\s+(.+?)(?:\s+(?:saying|say|that)\s+|\s*:\s*)(.+)$""", ic)
    private val sepEn = Regex("""\s+(?:saying|say|that says|that)\s+|\s*:\s*""", ic)
    private val viaEn = Regex("""\s+(?:on|via|using|through|by)\s+(whats\s*app|sms|text(?:\s*message)?)$""", ic)

    private val bnChan = """(?:(হোয়াটস\s?অ্যাপে?|এসএমএস(?:\s?এ)?)\s+)?"""
    private val msgBnA = Regex("""^(.+?)\s*(?:কে|রে)\s+$bnChan(?:একটা\s+)?(?:মেসেজ|ম্যাসেজ|এসএমএস|বার্তা)\s*(?:(?:পাঠাও|পাঠান|দাও|দে|করো|কর)\s*)?(.*)$""")
    private val msgBnB = Regex("""^(.+?)\s*(?:কে|রে)\s+$bnChan(.+?)\s*লিখে\s*(?:মেসেজ\s*)?(?:পাঠাও|পাঠান|দাও)$""")
    private val msgBnC = Regex("""^(.+?)\s*(?:কে|রে)\s+(হোয়াটস\s?অ্যাপে?|এসএমএস(?:\s?এ)?)\s+(.+?)\s*(?:পাঠাও|পাঠান)$""")
    private val msgBnD = Regex("""^(.+?)\s*(?:কে|রে)\s+$bnChan(?:বলো|বলে দাও|বল|জানাও|জানিয়ে দাও)\s+(?:যে\s+)?(.+)$""")

    private fun chan(s: String?): Channel {
        val x = (s ?: "").lowercase()
        return when {
            x.contains("whats") || x.contains("হোয়াটস") -> Channel.WHATSAPP
            x.contains("sms") || x.contains("text") || x.contains("এসএমএস") -> Channel.SMS
            else -> Channel.AUTO
        }
    }

    private fun parseMessage(t: String): Action? {
        msgEn2.matchEntire(t)?.let { m ->
            return Action.SendMessage(m.groupValues[2].trim(), m.groupValues[3].trim(), chan(m.groupValues[1]))
        }
        msgEn.matchEntire(t)?.let { m ->
            var channel = chan(m.groupValues[1])
            var rest = m.groupValues[2].trim()
            var body: String? = null
            sepEn.find(rest)?.let { s ->
                body = rest.substring(s.range.last + 1).trim().ifEmpty { null }
                rest = rest.substring(0, s.range.first).trim()
            }
            viaEn.find(rest)?.let { v ->
                channel = chan(v.groupValues[1])
                rest = rest.removeRange(v.range).trim()
            }
            if (rest.isNotEmpty()) return Action.SendMessage(rest, body, channel)
        }
        msgBnC.matchEntire(t)?.let { m -> return Action.SendMessage(m.groupValues[1].trim(), m.groupValues[3].trim(), chan(m.groupValues[2])) }
        msgBnB.matchEntire(t)?.let { m -> return Action.SendMessage(m.groupValues[1].trim(), m.groupValues[3].trim(), chan(m.groupValues[2])) }
        msgBnD.matchEntire(t)?.let { m -> return Action.SendMessage(m.groupValues[1].trim(), m.groupValues[3].trim(), chan(m.groupValues[2])) }
        msgBnA.matchEntire(t)?.let { m ->
            return Action.SendMessage(m.groupValues[1].trim(), m.groupValues[3].trim().ifEmpty { null }, chan(m.groupValues[2]))
        }
        return null
    }

    private val chatEn = Regex("""^(?:open\s+)?(?:a\s+)?(whats\s*app\s+|sms\s+)?chat\s+(?:with|to)\s+(.+)$""", ic)
    private val chatBn = Regex("""^(.+?)\s*(?:এর|র)?\s*(?:সাথে\s*|সঙ্গে\s*)?(হোয়াটস\s?অ্যাপে?\s*)?চ্যাট\s*(?:খোলো|খুলো|ওপেন করো|খুলে দাও|করো)$""")

    private fun parseChat(t: String): Action? {
        chatEn.matchEntire(t)?.let { m -> return Action.OpenChat(m.groupValues[2].trim(), chan(m.groupValues[1])) }
        chatBn.matchEntire(t)?.let { m -> return Action.OpenChat(m.groupValues[1].trim(), chan(m.groupValues[2])) }
        return null
    }

    // ------------------------------------------------------------------ open app

    private val openEn = Regex("""^(?:open|launch|start|run)\s+(.+)$""", ic)
    private val openBn = Regex("""^(.+?)\s*(?:খোলো|খুলো|খুলে দাও|খুলে দিন|ওপেন করো|ওপেন কর|চালু করো|চালু কর)$""")

    private fun parseOpen(t: String): Action? {
        val n = (openEn.matchEntire(t) ?: openBn.matchEntire(t))?.groupValues?.get(1)?.trim()
        return if (n.isNullOrEmpty()) null else Action.OpenApp(n)
    }

    // ------------------------------------------------------------------ compound / dialect commands

    /** "<app> ঢুইকা/ঢুকে/খুলে <what to do inside it>": one sentence, open + act. */
    private const val CONNECTORS = "খোলা|খুলা|খোলো|খুলো|খোল|খুল|ওপেন|ঢুইকা|ঢুইক্যা|ঢুকে|ঢুকিয়ে|খুলে|খুলিয়ে|খুইলা|খুইল্যা|ওপেন করে|ওপেন কইরা|চালু করে|গিয়ে|গিয়া"
    private val compoundRe = Regex("""^(.+?)\s*(?:এ|তে|ে)?\s+($CONNECTORS)\s+(.+)$""", ic)
    private val appDirectRe = Regex("""^(youtube|ইউটিউব|whats\s*app|হোয়াটস\s?অ্যাপ)\s*(?:এ|তে|ে|-এ)\s+(.+)$""", ic)
    private val leadConnector = Regex("""^(?:$CONNECTORS)\s+""")
    private val weakConnectors = setOf("গিয়ে", "গিয়া")

    private const val YT_VERB = "(?:চালিয়ে দাও|চালিয়ে দিন|চালাইয়া দাও|চালাও|চালা|বাজাও|শোনাও|দেখাও|ছাড়ো|ছাড়|প্লে করো|প্লে কর|সার্চ করো|সার্চ কর|খোঁজো|খুঁজো|খুলো|খোলো|দাও)"
    private val ytPlayVerbs = setOf(
        "চালিয়ে দাও", "চালিয়ে দিন", "চালাইয়া দাও", "চালাও", "চালা", "বাজাও", "শোনাও", "দেখাও", "ছাড়ো", "ছাড়", "প্লে করো", "প্লে কর"
    )
    private val ytInnerBn = Regex("""^(.+?)\s*($YT_VERB)(?:\s*(?:বা|অথবা|কিংবা|or)\s*$YT_VERB)*$""", ic)
    private val ytInnerEn = Regex("""^(play|search(?:\s+for)?|find|watch)\s+(.+)$""", ic)

    private fun appKind(raw: String): Int {
        val x = raw.lowercase().replace(" ", "")
        return when {
            x.contains("whatsapp") || x.contains("হোয়াটস") -> 1
            x.contains("youtube") || x.contains("ইউটিউব") -> 2
            else -> 0
        }
    }

    private val fillerWords = Regex("(?:^|\\s)(?:এটু|একটু|খুব|একটা|একটি|কোনো|যেকোনো|any|a|some)(?=\\s|$)", RegexOption.IGNORE_CASE)

    private fun tidyQuery(q: String): String =
        q.replace(Regex("""\s*[/|,]\s*"""), " ").replace(Regex("""\s+"""), " ").trim()

    private fun parseYoutubeInner(rest: String): Action? {
        val r = clean(rest)
        if (r.isEmpty()) return null
        ytInnerBn.matchEntire(r)?.let { m ->
            val q = tidyQuery(m.groupValues[1])
            if (q.isNotEmpty()) return Action.SearchYoutube(q, m.groupValues[2] in ytPlayVerbs)
        }
        ytInnerEn.matchEntire(r)?.let { m ->
            return Action.SearchYoutube(tidyQuery(m.groupValues[2]), m.groupValues[1].lowercase().let { it.startsWith("play") || it.startsWith("watch") })
        }
        return Action.SearchYoutube(tidyQuery(r), false)
    }

    /** Inside WhatsApp every call / message / chat request uses WhatsApp, whatever the verb. */
    private fun parseWhatsAppInner(rest: String): Action? {
        val r = clean(rest)
        (parseCall(r) as? Action.MakeCall)?.let { return it.copy(whatsapp = true) }
        (parseMessage(r) as? Action.SendMessage)?.let { return it.copy(channel = Channel.WHATSAPP) }
        (parseChat(r) as? Action.OpenChat)?.let { return it.copy(channel = Channel.WHATSAPP) }
        return null
    }

    private fun inApp(appRaw: String, rest: String, weak: Boolean): Action? = when (appKind(appRaw)) {
        1 -> parseWhatsAppInner(rest) ?: Action.OpenApp("whatsapp", leftover = rest)
        2 -> parseYoutubeInner(rest) ?: Action.OpenApp("youtube", leftover = rest)
        else ->
            if (!weak && appRaw.trim().split(Regex("""\s+""")).size <= 3) Action.OpenApp(appRaw.trim(), leftover = rest, strict = true)
            else null
    }

    private fun parseCompound(t: String): Action? {
        // "হোয়াটসঅ্যাপে ঢুইকা …": drop the connector word that follows the app name.
        appDirectRe.matchEntire(t)?.let { m -> return inApp(m.groupValues[1], leadConnector.replace(m.groupValues[2], ""), weak = false) }
        val m = compoundRe.matchEntire(t) ?: return null
        return inApp(m.groupValues[1], m.groupValues[3], weak = m.groupValues[2] in weakConnectors)
    }

    // ------------------------------------------------------------------ pronouns

    private val pronouns = setOf(
        // Bengali (after the case suffix কে/রে was stripped, and full forms)
        "ও", "ওকে", "ওরে", "তা", "তাকে", "তারে", "হে", "হেরে", "ওনা", "ওনাকে", "তাঁ", "তাঁকে", "উনি", "ওনার", "সে", "ওই লোক", "ওই ব্যক্তি",
        // English
        "him", "her", "them", "he", "she", "that person", "this person", "same person", "the same person"
    )

    fun isPronoun(who: String): Boolean = who.trim().lowercase() in pronouns
}
