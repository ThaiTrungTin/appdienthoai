package com.thaitrungtin.docthongbao.core

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

data class UnreadNotifEntry(
    val key: String,
    val packageName: String,
    val postTimeMs: Long
)

/**
 * Pure-Kotlin filter for deciding which active notifications in the notification shade
 * represent genuine unread app notifications to show as app icons on the Dynamic Island Widget pill.
 */
object UnreadNotifFilter {

    private val IGNORED_SYSTEM_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.providers.downloads",
        "com.miui.securitycenter",
        "com.miui.powerkeeper",
        "com.miui.systemAdSolution",
        "com.xiaomi.xmsf",
        "com.google.android.gms",
        "com.google.android.inputmethod.latin"
    )

    fun shouldInclude(
        packageName: String,
        ownPackageName: String,
        isClearable: Boolean,
        isOngoing: Boolean,
        isForegroundService: Boolean,
        isGroupSummary: Boolean,
        category: String?
    ): Boolean {
        if (packageName.isBlank() || packageName == ownPackageName) return false
        if (packageName in IGNORED_SYSTEM_PACKAGES) return false
        if (!isClearable || isOngoing || isForegroundService) return false
        if (isGroupSummary) return false
        if (category == "service" || category == "transport" || category == "progress" || category == "sys") {
            return false
        }
        return true
    }

    /**
     * Deduplicates unread notification entries by packageName, keeping newest first.
     */
    fun distinctLatestPackages(entries: Collection<UnreadNotifEntry>, maxCount: Int = 8): List<String> {
        if (entries.isEmpty()) return emptyList()
        val latestByPkg = HashMap<String, Long>()
        for (e in entries) {
            val prev = latestByPkg[e.packageName]
            if (prev == null || e.postTimeMs > prev) {
                latestByPkg[e.packageName] = e.postTimeMs
            }
        }
        return latestByPkg.entries
            .sortedByDescending { it.value }
            .take(maxCount)
            .map { it.key }
    }
}

/**
 * Live thread-safe store tracking unread clearable notifications currently sitting in the status bar.
 */
object UnreadNotifStore {

    private val entries = ConcurrentHashMap<String, UnreadNotifEntry>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun replaceAll(newEntries: List<UnreadNotifEntry>) {
        val before = UnreadNotifFilter.distinctLatestPackages(entries.values)
        entries.clear()
        for (e in newEntries) {
            entries[e.key] = e
        }
        val after = UnreadNotifFilter.distinctLatestPackages(entries.values)
        if (before != after) {
            notifyListeners()
        }
    }

    fun onPosted(entry: UnreadNotifEntry) {
        val prev = entries.put(entry.key, entry)
        if (prev == null || prev.packageName != entry.packageName) {
            notifyListeners()
        }
    }

    fun onRemoved(key: String) {
        if (entries.remove(key) != null) {
            notifyListeners()
        }
    }

    fun distinctPackages(maxCount: Int = 8): List<String> =
        UnreadNotifFilter.distinctLatestPackages(entries.values, maxCount)

    private fun notifyListeners() {
        for (l in listeners) {
            runCatching { l() }
        }
    }
}
