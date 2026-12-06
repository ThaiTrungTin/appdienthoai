package com.thaitrungtin.docthongbao.core

import android.app.PendingIntent
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

enum class DeliveryStage(
    val stepIndex: Int,
    val defaultProgress: Int,
    val shortLabelVi: String,
    val pillFallbackVi: String
) {
    CONFIRMED(0, 20, "Đã xác nhận", "Xác nhận"),
    PREPARING(1, 45, "Đang chuẩn bị", "Đang làm"),
    ON_THE_WAY(2, 75, "Đang giao", "Đang giao"),
    ARRIVING(3, 92, "Sắp tới nơi", "Sắp tới"),
    COMPLETED(3, 100, "Hoàn thành", "Đã xong")
}

data class DeliveryAppProfile(
    val displayName: String,
    val accentColor: Int,
    val isRideOrFood: Boolean,
    val requiresStrictOrderKeywords: Boolean = false
)

data class TrackedOrder(
    val key: String,
    val packageName: String,
    val appName: String,
    val accentColor: Int,
    val title: String,
    val detail: String,
    val stage: DeliveryStage,
    val progressPercent: Int,
    val compactBadge: String,
    val licensePlate: String?,
    val isOngoing: Boolean,
    val updatedAtMs: Long,
    val contentIntent: PendingIntent? = null,
    val isDemo: Boolean = false
)

/**
 * Pure-Kotlin parser for Vietnamese ride-hailing & delivery notifications
 * (Shopee, ShopeeFood, Grab, Be, Xanh SM, Gojek, GHN, GHTK, Viettel Post, J&T, Lazada, Ahamove, Lalamove, Tiki, SPX).
 * 100% offline & JVM unit-testable.
 */
object DeliveryOrderParser {

    private val APP_PROFILES: Map<String, DeliveryAppProfile> = mapOf(
        "com.shopee.vn" to DeliveryAppProfile("Shopee", 0xFFFF5722.toInt(), isRideOrFood = false),
        "com.shopee.spx" to DeliveryAppProfile("SPX", 0xFFEA580C.toInt(), isRideOrFood = false),
        "com.deliverynow" to DeliveryAppProfile("ShopeeFood", 0xFFFF5722.toInt(), isRideOrFood = true),
        "com.shopeefood.vn" to DeliveryAppProfile("ShopeeFood", 0xFFFF5722.toInt(), isRideOrFood = true),
        "com.now.vn" to DeliveryAppProfile("ShopeeFood", 0xFFFF5722.toInt(), isRideOrFood = true),
        "com.grabtaxi.passenger" to DeliveryAppProfile("Grab", 0xFF22C55E.toInt(), isRideOrFood = true),
        "xyz.be.customer" to DeliveryAppProfile("Be", 0xFFFBBF24.toInt(), isRideOrFood = true),
        "com.gsm.customer" to DeliveryAppProfile("Xanh SM", 0xFF22D3EE.toInt(), isRideOrFood = true),
        "com.gojek.app" to DeliveryAppProfile("Gojek", 0xFF22C55E.toInt(), isRideOrFood = true),
        "com.lazada.android" to DeliveryAppProfile("Lazada", 0xFF3B82F6.toInt(), isRideOrFood = false),
        "vn.tiki.app.tikiandroid" to DeliveryAppProfile("Tiki", 0xFF38BDF8.toInt(), isRideOrFood = false),
        "vn.ghn.app.ghn" to DeliveryAppProfile("GHN", 0xFFFB923C.toInt(), isRideOrFood = false),
        "vn.giaohangtietkiem.app" to DeliveryAppProfile("GHTK", 0xFF22C55E.toInt(), isRideOrFood = false),
        "com.viettel.ViettelPost" to DeliveryAppProfile("Viettel Post", 0xFFF87171.toInt(), isRideOrFood = false),
        "com.jtexpress.vn" to DeliveryAppProfile("J&T", 0xFFF87171.toInt(), isRideOrFood = false),
        "com.msd.JTClient" to DeliveryAppProfile("J&T", 0xFFF87171.toInt(), isRideOrFood = false),
        "com.ahamove.user" to DeliveryAppProfile("Ahamove", 0xFFFB923C.toInt(), isRideOrFood = true),
        "com.lalamove.global.messenger.client" to DeliveryAppProfile("Lalamove", 0xFFFB923C.toInt(), isRideOrFood = true),
        "com.ss.android.ugc.trill" to DeliveryAppProfile("TikTok Shop", 0xFFF43F5E.toInt(), isRideOrFood = false, requiresStrictOrderKeywords = true),
        "com.zhiliaoapp.musically" to DeliveryAppProfile("TikTok Shop", 0xFFF43F5E.toInt(), isRideOrFood = false, requiresStrictOrderKeywords = true)
    )

    private val PROMO_SPAM_KEYWORDS = listOf(
        "voucher", "ma giam gia", "flash sale", "hoan xu", "san sale", "freeship",
        "uu dai", "khuyen mai", "qua tang", "livestream", "shopee live", "shopee video",
        "choi game", "vong quay", "tich diem", "danh gia san pham", "danh gia tai xe",
        "nhac ban", "bo lo", "giat deal", "deal soc", "giam toi", "giam den", "giam ngay",
        "mua ngay", "nap the", "thanh toan hoa don", "sieu sale", "khung gio vang"
    )

    private val ORDER_CONTEXT_KEYWORDS = listOf(
        "don hang", "giao hang", "van chuyen", "shipper", "buu ta", "tai xe",
        "chuyen di", "dang giao", "dang den", "dang toi", "dang don", "dang lay",
        "dang chuan bi", "quan dang lam", "sap toi", "sap den", "da den",
        "tim tai xe", "xac nhan don", "kho phan loai", "dang trung chuyen",
        "arriving", "on the way", "driver", "picking up", "preparing", "delivered", "order"
    )

    private val ARRIVING_KEYWORDS = listOf(
        "sap toi", "sap den", "da den noi", "da den diem don", "da toi noi",
        "da toi diem don", "duoi sanh", "ra nhan hang", "vui long nhan",
        "arriving", "has arrived", "at pickup", "outside"
    )

    private val COMPLETED_KEYWORDS = listOf(
        "giao thanh cong", "da giao hang thanh cong", "da giao thanh cong", "da nhan duoc hang",
        "hoan thanh chuyen", "ket thuc chuyen", "delivered", "trip completed", "order completed",
        "da huy don", "huy chuyen"
    )

    private val ON_THE_WAY_KEYWORDS = listOf(
        "dang giao", "dang tren duong", "tren duong giao", "dang den don", "dang toi don",
        "dang den ban", "dang di chuyen", "shipper dang", "tai xe dang den", "tai xe dang toi",
        "tai xe dang giao", "buu ta dang giao", "on the way", "heading to", "in transit", "out for delivery"
    )

    private val PREPARING_KEYWORDS = listOf(
        "dang chuan bi", "quan dang lam", "nha hang dang", "dang lam mon",
        "dang lay hang", "dang den lay", "dang dong goi", "cho lay hang",
        "kho phan loai", "trung chuyen", "preparing", "picking up", "packing"
    )

    private val CONFIRMED_KEYWORDS = listOf(
        "da xac nhan", "dang tim tai xe", "da dat xe", "da dat don", "da tiep nhan",
        "tim thay tai xe", "tai xe da nhan", "confirmed", "finding driver", "booking confirmed"
    )

    private val ETA_REGEX = Regex("""(\d{1,3})\s*(?:phut|mins?|minutes?|\bp\b)""", RegexOption.IGNORE_CASE)
    private val DISTANCE_KM_REGEX = Regex("""(\d+(?:[.,]\d+)?)\s*km\b""", RegexOption.IGNORE_CASE)
    private val DISTANCE_M_REGEX = Regex("""(\d{2,4})\s*m\b""", RegexOption.IGNORE_CASE)
    private val VN_PLATE_REGEX = Regex("""\b(\d{2}[A-Z]{1,2}\d?[-.\s]?\d{3,5}(?:\.\d{2})?)\b""")

    fun profileForPackage(packageName: String): DeliveryAppProfile? {
        APP_PROFILES[packageName]?.let { return it }
        val lower = packageName.lowercase(Locale.ROOT)
        return when {
            lower.contains("shopeefood") || lower.contains("deliverynow") ->
                DeliveryAppProfile("ShopeeFood", 0xFFFF5722.toInt(), isRideOrFood = true)
            lower.contains("shopee") ->
                DeliveryAppProfile("Shopee", 0xFFFF5722.toInt(), isRideOrFood = false)
            lower.contains("grabtaxi") ->
                DeliveryAppProfile("Grab", 0xFF22C55E.toInt(), isRideOrFood = true)
            lower.contains(".be.customer") ->
                DeliveryAppProfile("Be", 0xFFFBBF24.toInt(), isRideOrFood = true)
            lower.contains("gsm.customer") || lower.contains("xanhsm") ->
                DeliveryAppProfile("Xanh SM", 0xFF22D3EE.toInt(), isRideOrFood = true)
            else -> null
        }
    }

    fun parse(
        key: String,
        packageName: String,
        rawTitle: String?,
        rawBody: String?,
        isOngoing: Boolean,
        progress: Int,
        progressMax: Int,
        updatedAtMs: Long,
        contentIntent: PendingIntent? = null
    ): TrackedOrder? {
        val profile = profileForPackage(packageName) ?: return null
        val title = rawTitle?.trim().orEmpty()
        val body = rawBody?.trim().orEmpty()
        if (title.isEmpty() && body.isEmpty()) return null

        val combinedRaw = if (body.isNotEmpty() && !body.equals(title, ignoreCase = true)) {
            "$title $body"
        } else {
            title
        }
        val norm = normalizeVi(combinedRaw)

        // Filter out marketing, vouchers, sales, games, review reminders
        if (!isOngoing && PROMO_SPAM_KEYWORDS.any { norm.contains(it) }) {
            return null
        }

        val hasOrderKeyword = ORDER_CONTEXT_KEYWORDS.any { norm.contains(it) }
        if (profile.requiresStrictOrderKeywords && !hasOrderKeyword) {
            return null
        }
        if (!isOngoing && !hasOrderKeyword && progressMax <= 0) {
            return null
        }

        val stage = classifyStage(norm, profile.isRideOrFood, isOngoing)
        val hasExplicitProgress = progressMax > 0 && progress in 0..progressMax
        val pct = if (hasExplicitProgress) {
            ((progress * 100) / progressMax).coerceIn(5, 100)
        } else {
            stage.defaultProgress
        }

        val plate = extractLicensePlate(combinedRaw)
        val compactBadge = extractCompactBadge(norm, stage, pct, hasExplicitProgress)

        val cleanTitle = title.ifEmpty { "${profile.displayName} · ${stage.shortLabelVi}" }
        val cleanDetail = body.ifEmpty {
            if (plate != null) "${stage.shortLabelVi} · $plate" else stage.shortLabelVi
        }

        return TrackedOrder(
            key = key,
            packageName = packageName,
            appName = profile.displayName,
            accentColor = profile.accentColor,
            title = cleanTitle,
            detail = cleanDetail,
            stage = stage,
            progressPercent = pct,
            compactBadge = compactBadge,
            licensePlate = plate,
            isOngoing = isOngoing,
            updatedAtMs = updatedAtMs,
            contentIntent = contentIntent
        )
    }

    private fun classifyStage(norm: String, isRideOrFood: Boolean, isOngoing: Boolean): DeliveryStage {
        return when {
            COMPLETED_KEYWORDS.any { norm.contains(it) } -> DeliveryStage.COMPLETED
            ARRIVING_KEYWORDS.any { norm.contains(it) } -> DeliveryStage.ARRIVING
            ON_THE_WAY_KEYWORDS.any { norm.contains(it) } -> DeliveryStage.ON_THE_WAY
            PREPARING_KEYWORDS.any { norm.contains(it) } -> DeliveryStage.PREPARING
            CONFIRMED_KEYWORDS.any { norm.contains(it) } -> DeliveryStage.CONFIRMED
            isOngoing && isRideOrFood -> DeliveryStage.ON_THE_WAY
            else -> DeliveryStage.CONFIRMED
        }
    }

    private fun extractCompactBadge(
        norm: String,
        stage: DeliveryStage,
        pct: Int,
        hasExplicitProgress: Boolean
    ): String {
        if (stage == DeliveryStage.COMPLETED) return stage.pillFallbackVi

        ETA_REGEX.find(norm)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { mins ->
            if (mins in 1..180) return "${mins}p"
        }
        DISTANCE_KM_REGEX.find(norm)?.groupValues?.getOrNull(1)?.let { km ->
            return "${km.replace(',', '.')}km"
        }
        DISTANCE_M_REGEX.find(norm)?.groupValues?.getOrNull(1)?.let { meters ->
            return "${meters}m"
        }
        if (hasExplicitProgress) return "$pct%"
        return stage.pillFallbackVi
    }

    private fun extractLicensePlate(raw: String): String? {
        val match = VN_PLATE_REGEX.find(raw.uppercase(Locale.US)) ?: return null
        val candidate = match.groupValues[1].trim()
        // Reject pure dates/prices or overly short tokens
        return candidate.takeIf { it.length in 7..12 && it.any { c -> c in 'A'..'Z' } }
    }

    private fun normalizeVi(input: String): String {
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        val stripped = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            val type = Character.getType(ch)
            if (type == Character.NON_SPACING_MARK.toInt()) continue
            stripped.append(
                when (ch) {
                    'đ' -> 'd'
                    'Đ' -> 'd'
                    else -> ch.lowercaseChar()
                }
            )
        }
        return stripped.toString()
    }
}

/**
 * Thread-safe in-memory live store of active tracked delivery & ride-hailing orders.
 * Notifies Dynamic Island overlay immediately when an order arrives, updates, completes, or clears.
 */
object DeliveryTrackerStore {

    private const val STALE_NON_ONGOING_MS = 45 * 60 * 1000L
    private const val COMPLETED_RETENTION_MS = 35 * 1000L
    private const val DEMO_KEY = "demo_shopeefood_order"

    private val orders = ConcurrentHashMap<String, TrackedOrder>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun onNotificationPosted(
        key: String,
        packageName: String,
        rawTitle: String?,
        rawBody: String?,
        isOngoing: Boolean,
        progress: Int,
        progressMax: Int,
        contentIntent: PendingIntent?,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val parsed = DeliveryOrderParser.parse(
            key = key,
            packageName = packageName,
            rawTitle = rawTitle,
            rawBody = rawBody,
            isOngoing = isOngoing,
            progress = progress,
            progressMax = progressMax,
            updatedAtMs = nowMs,
            contentIntent = contentIntent
        ) ?: return false

        // Keep at most one card per notification key (and replace older non-ongoing cards of same package)
        if (!isOngoing) {
            val staleKeys = orders.values
                .filter { it.packageName == packageName && !it.isOngoing && it.key != key }
                .map { it.key }
            staleKeys.forEach { orders.remove(it) }
        }
        orders[key] = parsed
        pruneExpired(nowMs)
        notifyListeners()
        return true
    }

    fun onNotificationRemoved(key: String) {
        if (orders.remove(key) != null) {
            notifyListeners()
        }
    }

    fun dismissOrder(key: String) {
        if (orders.remove(key) != null) {
            notifyListeners()
        }
    }

    fun postDemoOrder(nowMs: Long = System.currentTimeMillis()) {
        orders[DEMO_KEY] = TrackedOrder(
            key = DEMO_KEY,
            packageName = "com.deliverynow",
            appName = "ShopeeFood",
            accentColor = 0xFFFF5722.toInt(),
            title = "Tài xế Nguyễn Văn Nam đang giao",
            detail = "Còn 4 phút · 350m · 59X3-456.78 · Trà sữa Phúc Long",
            stage = DeliveryStage.ON_THE_WAY,
            progressPercent = 76,
            compactBadge = "4p",
            licensePlate = "59X3-456.78",
            isOngoing = false,
            updatedAtMs = nowMs,
            contentIntent = null,
            isDemo = true
        )
        notifyListeners()
    }

    fun snapshot(nowMs: Long = System.currentTimeMillis()): List<TrackedOrder> {
        pruneExpired(nowMs)
        return orders.values
            .sortedWith(compareByDescending<TrackedOrder> { it.isOngoing }.thenByDescending { it.updatedAtMs })
    }

    fun clearAll() {
        if (orders.isNotEmpty()) {
            orders.clear()
            notifyListeners()
        }
    }

    private fun pruneExpired(nowMs: Long) {
        val expired = orders.values.filter { order ->
            when {
                order.isDemo -> (nowMs - order.updatedAtMs) > 60_000L
                order.stage == DeliveryStage.COMPLETED -> (nowMs - order.updatedAtMs) > COMPLETED_RETENTION_MS
                !order.isOngoing -> (nowMs - order.updatedAtMs) > STALE_NON_ONGOING_MS
                else -> false
            }
        }
        expired.forEach { orders.remove(it.key) }
    }

    private fun notifyListeners() {
        for (l in listeners) {
            runCatching { l() }
        }
    }
}
