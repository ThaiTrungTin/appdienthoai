package com.thaitrungtin.docthongbao.core

import android.app.PendingIntent
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

data class UnreadNotifEntry(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val body: String,
    val postTimeMs: Long,
    val messageCount: Int = 1,
    val contentIntent: PendingIntent? = null
)

data class UnreadAppGroup(
    val packageName: String,
    val appName: String,
    val count: Int,
    val latestTitle: String,
    val latestBody: String,
    val latestTimeMs: Long,
    val latestContentIntent: PendingIntent?,
    val entries: List<UnreadNotifEntry>
)

/**
 * Pure-Kotlin filter & per-app grouper for unread clearable notifications currently sitting in the shade.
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
     * Groups unread notifications by app package, computes accurate per-app unread count,
     * preserves latest sender/message & PendingIntent, and sorts newest app first.
     */
    fun groupByApp(entries: Collection<UnreadNotifEntry>, maxApps: Int = 8): List<UnreadAppGroup> {
        if (entries.isEmpty()) return emptyList()
        val byPkg = HashMap<String, MutableList<UnreadNotifEntry>>()
        for (e in entries) {
            byPkg.getOrPut(e.packageName) { ArrayList() }.add(e)
        }
        return byPkg.values.map { list ->
            val sorted = list.sortedByDescending { it.postTimeMs }
            val latest = sorted.first()
            val totalCount = sorted.sumOf { it.messageCount.coerceAtLeast(1) }
            UnreadAppGroup(
                packageName = latest.packageName,
                appName = latest.appName.ifBlank { latest.packageName },
                count = totalCount,
                latestTitle = latest.title.ifBlank { latest.appName },
                latestBody = latest.body,
                latestTimeMs = latest.postTimeMs,
                latestContentIntent = latest.contentIntent,
                entries = sorted.take(5)
            )
        }.sortedByDescending { it.latestTimeMs }.take(maxApps)
    }

    fun distinctLatestPackages(entries: Collection<UnreadNotifEntry>, maxCount: Int = 8): List<String> =
        groupByApp(entries, maxCount).map { it.packageName }
}

/**
 * Live thread-safe store of active unread notifications (with per-app counts, titles, bodies & PendingIntents).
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
        entries.clear()
        for (e in newEntries) {
            entries[e.key] = e
        }
        notifyListeners()
    }

    fun onPosted(entry: UnreadNotifEntry) {
        entries[entry.key] = entry
        notifyListeners()
    }

    fun onRemoved(key: String) {
        if (entries.remove(key) != null) {
            notifyListeners()
        }
    }

    fun dismissApp(packageName: String): List<String> {
        val keys = entries.values.filter { it.packageName == packageName }.map { it.key }
        if (keys.isNotEmpty()) {
            keys.forEach { entries.remove(it) }
            notifyListeners()
        }
        return keys
    }

    fun groupedApps(maxApps: Int = 8): List<UnreadAppGroup> =
        UnreadNotifFilter.groupByApp(entries.values, maxApps)

    fun distinctPackages(maxCount: Int = 8): List<String> =
        UnreadNotifFilter.distinctLatestPackages(entries.values, maxCount)

    private fun notifyListeners() {
        for (l in listeners) {
            runCatching { l() }
        }
    }
}
