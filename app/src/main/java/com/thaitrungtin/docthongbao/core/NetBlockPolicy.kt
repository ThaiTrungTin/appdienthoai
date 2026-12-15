package com.thaitrungtin.docthongbao.core

/**
 * Pure-Kotlin policy & safety filter for the Local-Only Per-App Network Blocker (VpnService).
 *
 * Strictly protects Google Play Services (FCM), Xiaomi Push (XMSF), system infrastructure, and
 * our own app so push notifications continue arriving while selected apps have zero Wi-Fi/cellular
 * internet access (preventing "Delivered" / "Seen" acknowledgements). 100% JVM unit-testable.
 */
object NetBlockPolicy {

    val NEVER_BLOCK_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.vending",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.xiaomi.xmsf",
        "com.miui.securitycenter",
        "com.miui.home",
        "com.mi.android.globallauncher"
    )

    val SUGGESTED_MESSAGING_PACKAGES: Set<String> = setOf(
        "com.facebook.orca",
        "com.zing.zalo",
        "org.telegram.messenger",
        "com.whatsapp",
        "com.instagram.android"
    )

    fun isProtectedPackage(packageName: String, ownPackageName: String): Boolean {
        val pkg = packageName.trim()
        if (pkg.isEmpty() || pkg == ownPackageName) return true
        return pkg in NEVER_BLOCK_PACKAGES
    }

    /**
     * Filters user-selected packages to a deterministic, safe list of installed packages
     * eligible for VpnService.Builder.addAllowedApplication(pkg).
     * Returning an empty list guarantees the VPN is NEVER started globally!
     */
    fun resolveEffectiveBlockedPackages(
        selectedPackages: Collection<String>,
        installedPackages: Set<String>,
        ownPackageName: String
    ): List<String> {
        if (selectedPackages.isEmpty() || installedPackages.isEmpty()) return emptyList()
        return selectedPackages
            .asSequence()
            .map { it.trim() }
            .filter { pkg ->
                pkg.isNotEmpty() &&
                    pkg in installedPackages &&
                    !isProtectedPackage(pkg, ownPackageName)
            }
            .distinct()
            .sorted()
            .toList()
    }

    fun formatBlockedSummary(appNames: List<String>): String {
        val clean = appNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return when {
            clean.isEmpty() -> "Chưa chọn ứng dụng nào"
            clean.size <= 3 -> clean.joinToString(", ")
            else -> "${clean.take(2).joinToString(", ")} và +${clean.size - 2} app khác"
        }
    }
}
