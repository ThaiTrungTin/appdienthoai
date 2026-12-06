package com.thaitrungtin.docthongbao.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import java.util.Locale

data class RamBoostResult(
    val freedBytes: Long,
    val availAfterGb: Float,
    val ramPercentAfter: Int
)

/**
 * Performs 1-tap instant background RAM cleanup right from the Home Screen widget
 * without launching any Settings/Security activity. Protects our app, the active music player,
 * and the current home launcher so playback and notifications are never interrupted.
 */
object RamBoostHelper {

    private val CORE_PROTECTED_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.bluetooth",
        "com.miui.home",
        "com.mi.android.globallauncher",
        "com.google.android.inputmethod.latin",
        "com.google.android.tts"
    )

    fun formatFreedMemory(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        val mb = safe / (1024.0 * 1024.0)
        return when {
            mb >= 1024.0 -> String.format(Locale.US, "%.2f GB", mb / 1024.0)
            mb >= 1.0 -> String.format(Locale.US, "%.0f MB", mb)
            else -> ""
        }
    }

    fun boostNow(context: Context, protectedPackages: Set<String> = emptySet()): RamBoostResult {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

        val before = ActivityManager.MemoryInfo()
        am.getMemoryInfo(before)

        val homePkg = runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            appCtx.packageManager.resolveActivity(homeIntent, 0)?.activityInfo?.packageName
        }.getOrNull()

        val skipSet = HashSet<String>(CORE_PROTECTED_PACKAGES.size + protectedPackages.size + 4).apply {
            addAll(CORE_PROTECTED_PACKAGES)
            addAll(protectedPackages)
            add(appCtx.packageName)
            if (!homePkg.isNullOrBlank()) add(homePkg)
        }

        // Attempt optional MIUI/HyperOS system quick-boost broadcast if ROM permits
        runCatching {
            appCtx.sendBroadcast(Intent("com.android.systemui.taskmanager.Clear"))
        }

        // Clean background cached processes safely using standard Android API
        val installed = runCatching { appCtx.packageManager.getInstalledApplications(0) }
            .getOrNull().orEmpty()
        for (app in installed) {
            val pkg = app.packageName ?: continue
            if (pkg in skipSet) continue
            val isPersistent = (app.flags and ApplicationInfo.FLAG_PERSISTENT) != 0
            if (isPersistent) continue
            runCatching { am.killBackgroundProcesses(pkg) }
        }

        runCatching { Runtime.getRuntime().gc() }
        runCatching { Thread.sleep(350L) }

        val after = ActivityManager.MemoryInfo()
        am.getMemoryInfo(after)

        val total = after.totalMem.coerceAtLeast(1L)
        val used = (total - after.availMem).coerceAtLeast(0L)
        val pctAfter = ((used * 100L) / total).toInt().coerceIn(0, 100)
        val freed = (after.availMem - before.availMem).coerceAtLeast(0L)
        val availGb = after.availMem / 1_000_000_000f

        return RamBoostResult(
            freedBytes = freed,
            availAfterGb = availGb,
            ramPercentAfter = pctAfter
        )
    }
}
