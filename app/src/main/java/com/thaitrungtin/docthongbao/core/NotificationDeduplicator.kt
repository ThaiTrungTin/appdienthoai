package com.thaitrungtin.docthongbao.core

import com.thaitrungtin.docthongbao.data.AppPriority

/**
 * Prevents repeated announcements when a sender or noisy app fires a burst of notifications
 * within a short cooldown window.
 */
class NotificationDeduplicator(
    private val maxEntries: Int = 64
) {
    private val lastSpokenAt = LinkedHashMap<String, Long>()

    @Synchronized
    fun shouldAllow(
        packageName: String,
        cleanTitle: String,
        priority: AppPriority,
        cooldownMs: Long,
        nowMs: Long
    ): Boolean {
        if (cooldownMs <= 0L) return true

        val key = buildKey(packageName, cleanTitle, priority)
        val previous = lastSpokenAt[key]
        if (previous != null && (nowMs - previous) in 0 until cooldownMs) {
            return false
        }

        lastSpokenAt[key] = nowMs
        prune(nowMs, cooldownMs)
        return true
    }

    @Synchronized
    fun clear() {
        lastSpokenAt.clear()
    }

    private fun buildKey(packageName: String, cleanTitle: String, priority: AppPriority): String {
        return when (priority) {
            // For Important apps, separate cooldown per sender so another person is still announced.
            AppPriority.IMPORTANT -> "$packageName|${cleanTitle.lowercase()}"
            // For Normal apps, one "Thông báo từ FPT" per cooldown window is enough.
            AppPriority.NORMAL -> packageName
            AppPriority.MUTED -> packageName
        }
    }

    private fun prune(nowMs: Long, cooldownMs: Long) {
        val expireBefore = nowMs - maxOf(cooldownMs * 2, 60_000L)
        val iter = lastSpokenAt.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value < expireBefore || lastSpokenAt.size > maxEntries) {
                iter.remove()
            }
        }
    }
}
