package com.thaitrungtin.docthongbao.data

import java.util.concurrent.CopyOnWriteArrayList

data class SpeechLogEntry(
    val timestampMs: Long,
    val appName: String,
    val detail: String,
    val priority: AppPriority,
    val spoken: Boolean,
    val packageName: String = "",
    val rawTitle: String = "",
    val rawBody: String = ""
)

/**
 * Lightweight in-memory ring buffer of recent notification events.
 * Zero disk I/O -> zero battery cost.
 */
object SpeechLogStore {

    private const val MAX_ENTRIES = 25
    private val lock = Any()
    private val entries = ArrayDeque<SpeechLogEntry>(MAX_ENTRIES)
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun add(entry: SpeechLogEntry) {
        synchronized(lock) {
            if (entries.size >= MAX_ENTRIES) {
                entries.removeLast()
            }
            entries.addFirst(entry)
        }
        notifyListeners()
    }

    fun snapshot(): List<SpeechLogEntry> = synchronized(lock) { entries.toList() }

    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
        notifyListeners()
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        for (listener in listeners) {
            listener()
        }
    }
}
