package com.shadow.assistant.actions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [number]: set for number searches. [waOnly]: found only through WhatsApp's own contact rows (no saved number). */
data class ContactHit(val id: Long, val name: String, val score: Int, val number: String? = null, val waOnly: Boolean = false)
data class ContactTarget(val name: String, val number: String, val contactId: Long? = null)

/** Looks contacts up dynamically (any name) with fuzzy matching; no names are hardcoded anywhere. */
object ContactResolver {
    private data class Row(val id: Long, val name: String)
    private data class PhoneRow(val id: Long, val name: String, val number: String, val digits: String)

    @Volatile private var cache: List<Row> = emptyList()
    @Volatile private var phones: List<PhoneRow> = emptyList()
    @Volatile private var loadedAt = 0L
    private const val TTL_MS = 60_000L

    fun hasPermission(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** How many contacts (with a phone number) were readable on the last load: shown in "not found" messages. */
    fun loadedCount(): Int = cache.size

    /**
     * Reads the Phone table (not Contacts.HAS_PHONE_NUMBER, which some devices set wrongly for synced contacts),
     * so every contact that really has a number is searchable by name or by number.
     */
    private suspend fun load(ctx: Context) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (cache.isNotEmpty() && now - loadedAt < TTL_MS) return@withContext
        val names = LinkedHashMap<Long, String>()
        val rows = ArrayList<PhoneRow>()
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1)?.trim().orEmpty()
                val number = c.getString(2)?.trim().orEmpty()
                if (name.isEmpty() || number.isEmpty()) continue
                names.putIfAbsent(id, name)
                rows += PhoneRow(id, name, number, number.filter { it.isDigit() })
            }
        }
        cache = names.map { Row(it.key, it.value) }
        phones = rows
        loadedAt = now
    }

    private suspend fun rows(ctx: Context): List<Row> { load(ctx); return cache }

    /** Contacts whose saved number ends with (or contains) the digits you said, e.g. "৪৯ ৫৯" -> ...4959. */
    suspend fun findByNumber(ctx: Context, digits: String): List<ContactHit> {
        load(ctx)
        val d = digits.filter { it.isDigit() }
        if (d.length < 2) return emptyList()
        val out = LinkedHashMap<Long, ContactHit>()
        for (p in phones) {
            val score = when {
                p.digits.endsWith(d) -> 95
                p.digits.contains(d) -> 80
                else -> continue
            }
            val old = out[p.id]
            if (old == null || score > old.score) out[p.id] = ContactHit(p.id, p.name, score, p.number)
        }
        return out.values.sortedByDescending { it.score }.take(6)
    }

    /** Best matches first (max 6). Empty when nothing is close enough. */
    suspend fun find(ctx: Context, query: String): List<ContactHit> {
        val variants = Fuzzy.bengaliVariants(query.trim())
        return rows(ctx).mapNotNull { r ->
            val s = variants.maxOf { Fuzzy.score(it, r.name) }
            if (s >= 60) ContactHit(r.id, r.name, s) else null
        }.sortedByDescending { it.score }.take(6)
    }

    /** First usable phone number for a contact (primary first). */
    suspend fun target(ctx: Context, hit: ContactHit): ContactTarget? = withContext(Dispatchers.IO) {
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID}=?",
            arrayOf(hit.id.toString()),
            "${ContactsContract.Data.IS_SUPER_PRIMARY} DESC, ${ContactsContract.Data.IS_PRIMARY} DESC"
        )?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0)?.trim().orEmpty()
                if (n.isNotEmpty()) return@withContext ContactTarget(hit.name, n, hit.id)
            }
        }
        null
    }

    /**
     * Names exactly as WhatsApp lists them (its voice/video-call rows). Finds people whose normal contact row has no
     * number or lives in another account, which the Phone table search cannot see.
     */
    suspend fun findWhatsApp(ctx: Context, query: String): List<ContactHit> = withContext(Dispatchers.IO) {
        val variants = Fuzzy.bengaliVariants(query.trim())
        val best = HashMap<Long, ContactHit>()
        try {
            ctx.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.Data.DISPLAY_NAME),
                "${ContactsContract.Data.MIMETYPE} IN (?, ?)",
                arrayOf(
                    "vnd.android.cursor.item/vnd.com.whatsapp.voip.call",
                    "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
                ),
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    val s = variants.maxOf { Fuzzy.score(it, name) }
                    if (s >= 60) {
                        val id = c.getLong(0)
                        val old = best[id]
                        if (old == null || old.score < s) best[id] = ContactHit(id, name, s, waOnly = true)
                    }
                }
            }
        } catch (e: SecurityException) {
            // no contacts permission: nothing to add
        }
        best.values.sortedByDescending { it.score }.take(6)
    }

    fun invalidate() { loadedAt = 0L }
}
