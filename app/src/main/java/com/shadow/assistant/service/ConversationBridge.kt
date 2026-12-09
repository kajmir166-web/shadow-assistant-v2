package com.shadow.assistant.service

import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Single hand-off point between the background wake-word service and the chat UI.
 * If the UI is alive it receives entries immediately; otherwise they wait in a small backlog and are replayed the next
 * time the chat opens, so both places always show the same conversation.
 */
object ConversationBridge {
    data class Entry(val user: String, val reply: String, val failed: Boolean)

    /** Set by the chat ViewModel. Invoked from a background thread: the receiver must hop to the main thread. */
    @Volatile var sink: ((Entry) -> Unit)? = null

    private val backlog = ConcurrentLinkedQueue<Entry>()

    fun publish(user: String, reply: String, failed: Boolean) {
        val e = Entry(user, reply, failed)
        val s = sink
        if (s != null) {
            s(e)
        } else {
            backlog.add(e)
            while (backlog.size > 50) backlog.poll()
        }
    }

    /** Entries produced while no chat UI was alive (oldest first). */
    fun drain(): List<Entry> {
        val out = ArrayList<Entry>()
        while (true) out += (backlog.poll() ?: break)
        return out
    }
}
