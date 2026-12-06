package com.thaitrungtin.docthongbao.core

import android.app.PendingIntent
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

enum class OrderKind {
    RIDE,
    DELIVERY;

    fun stepLabelsVi(): List<String> = when (this) {
        RIDE -> listOf("Tìm xe", "Đang đến", "Trên xe", "Đã đến")
        DELIVERY -> listOf("Xác nhận", "Chuẩn bị", "Đang giao", "Tới nơi")
    }
}

enum class DeliveryStage(
    val stepIndex: Int,
    val defaultProgress: Int,
    val shortLabelVi: String,
    val pillFallbackVi: String,
    val rideLabelVi: String,
    val ridePillFallbackVi: String
) {
    CONFIRMED(0, 20, "Đã xác nhận", "Xác nhận", "Đã nhận xe", "Tìm xe"),
    PREPARING(1, 48, "Đang chuẩn bị", "Đang làm", "Tài xế đang đến", "Đang đến"),
    ON_THE_WAY(2, 78, "Đang giao", "Đang giao", "Đang trên chuyến", "Trên xe"),
    ARRIVING(3, 92, "Sắp tới nơi", "Sắp tới", "Sắp tới nơi", "Tới nơi"),
    COMPLETED(3, 100, "Hoàn thành", "Đã xong", "Hoàn thành", "Đã xong");

    fun labelFor(kind: OrderKind): String = if (kind == OrderKind.RIDE) rideLabelVi else shortLabelVi

    fun pillFallbackFor(kind: OrderKind): String =
        if (kind == OrderKind.RIDE) ridePillFallbackVi else pillFallbackVi
}

data class DeliveryAppProfile(
    val displayName: String,
    val accentColor: Int,
    val isRideOrFood: Boolean,
    val defaultKind: OrderKind = OrderKind.DELIVERY,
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
    val isDemo: Boolean = false,
    val orderKind: OrderKind = OrderKind.DELIVERY,
    val driverName: String? = null,
    val statusLabel: String = stage.labelFor(orderKind)
)

/**
 * Pure-Kotlin parser for Vietnamese ride-hailing & delivery notifications
 * (Grab, Xanh SM, Be, Gojek, ShopeeFood, Shopee, SPX, GHN, GHTK, Viettel Post, J&T, Lazada, Ahamove, Lalamove, Tiki).
 *
 * Strictly filters out useless background GPS / safety service notifications (e.g. Grab's
 * "Ứng dụng đang chạy ở chế độ nền / Theo dõi vị trí được kích hoạt...") so cards only appear
 * for genuine active rides or deliveries. 100% offline & JVM unit-testable.
 */
object DeliveryOrderParser {

    private val APP_PROFILES: Map<String, DeliveryAppProfile> = mapOf(
        "com.shopee.vn" to DeliveryAppProfile("Shopee", 0xFFFF5722.toInt(), isRideOrFood = false),
        "com.shopee.spx" to DeliveryAppProfile("SPX", 0xFFEA580C.toInt(), isRideOrFood = false),
        "com.deliverynow" to DeliveryAppProfile("ShopeeFood", 0xFFFF5722.toInt(), isRideOrFood = true),
        "com.shopeefood.vn" to DeliveryAppProfile("ShopeeFood", 0xFFFF5722.toInt(), isRideOrFood = true),
        "com.now.vn" to DeliveryAppProfile("ShopeeFood", 0xFFFF5722.toInt(), isRideOrFood = true),
        "com.grabtaxi.passenger" to DeliveryAppProfile("Grab", 0xFF22C55E.toInt(), isRideOrFood = true, defaultKind = OrderKind.RIDE),
        "xyz.be.customer" to DeliveryAppProfile("Be", 0xFFFBBF24.toInt(), isRideOrFood = true, defaultKind = OrderKind.RIDE),
        "com.gsm.customer" to DeliveryAppProfile("Xanh SM", 0xFF22D3EE.toInt(), isRideOrFood = true, defaultKind = OrderKind.RIDE),
        "com.gojek.app" to DeliveryAppProfile("Gojek", 0xFF22C55E.toInt(), isRideOrFood = true, defaultKind = OrderKind.RIDE),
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

    /**
     * Background GPS / foreground-service notifications posted by Grab, Be, Xanh SM, Shopee...
     * that carry NO real trip/order progress (e.g. "Ứng dụng đang chạy ở chế độ nền").
     */
    private val BACKGROUND_SERVICE_NOISE_KEYWORDS = listOf(
        "dang chay o che do nen",
        "ung dung dang chay",
        "chay o che do nen",
        "chay ngam",
        "theo doi vi tri duoc kich hoat",
        "vi su an toan cua ban",
        "dang theo doi vi tri",
        "theo doi vi tri trong suot",
        "chia se vi tri an toan",
        "app is running in the background",
        "running in the background",
        "running in background",
        "location tracking is active",
        "tracking your location",
        "location services",
        "background location",
        "for your safety",
        "giu ung dung mo",
        "keep app open",
        "dang dong bo",
        "dang ket noi may chu",
        "dang cap nhat ung dung",
        "dang tai du lieu"
    )

    private val PROMO_SPAM_KEYWORDS = listOf(
        "voucher", "ma giam gia", "flash sale", "hoan xu", "san sale", "freeship",
        "uu dai", "khuyen mai", "qua tang", "livestream", "shopee live", "shopee video",
        "choi game", "vong quay", "tich diem", "danh gia san pham", "danh gia tai xe",
        "danh gia chuyen di", "nhac ban", "bo lo", "giat deal", "deal soc",
        "giam toi", "giam den", "giam ngay", "mua ngay", "nap the",
        "thanh toan hoa don", "sieu sale", "khung gio vang", "mon hoi", "grabunlimited",
        "grabrewards", "thuong diem", "hoan tien", "dat ngay"
    )

    private val RIDE_CONTEXT_KEYWORDS = listOf(
        "dat xe", "tai xe dang den", "tai xe dang toi", "tai xe da den", "tai xe da toi",
        "tai xe da nhan", "tim tai xe", "tim thay tai xe", "da co tai xe", "diem don",
        "den don", "toi don", "don ban", "len xe", "tren xe", "chuyen di", "chuyen xe",
        "grabbike", "grabcar", "grabtaxi", "bebike", "becar", "betaxi",
        "xanh sm", "xanh bike", "xanh car", "goride", "gocar",
        "driver is arriving", "driver has arrived", "driver is on the way",
        "heading to pickup", "at pickup", "at pick-up", "trip started",
        "ride confirmed", "on your trip", "enjoy your ride", "your driver"
    )

    private val FOOD_DELIVERY_KEYWORDS = listOf(
        "grabfood", "grabexpress", "grabmart", "befood", "bedelivery", "shopeefood",
        "giao do an", "giao hang", "don hang", "shipper", "buu ta", "mon an",
        "nha hang", "quan dang", "dang lam mon", "dang lay hang", "dang dong goi",
        "kho phan loai", "trung chuyen", "kien hang", "buu kien", "van chuyen",
        "giao thanh cong", "giao thanh", "ra nhan hang", "da dat don", "xac nhan don",
        "express", "food", "mart", "delivered", "out for delivery", "preparing your order",
        "order confirmed"
    )

    private val ORDER_CONTEXT_KEYWORDS = (RIDE_CONTEXT_KEYWORDS + FOOD_DELIVERY_KEYWORDS + listOf(
        "tai xe", "dang giao", "dang den", "dang toi", "dang chuan bi", "sap toi", "sap den",
        "da den", "arriving", "on the way", "driver", "picking up", "preparing", "order"
    )).distinct()

    // Ride-specific stage keywords
    private val RIDE_COMPLETED_KEYWORDS = listOf(
        "hoan thanh chuyen", "ket thuc chuyen", "chuyen di da ket thuc", "da hoan thanh",
        "cam on ban da su dung", "da huy chuyen", "huy chuyen", "trip completed",
        "ride completed", "trip cancelled", "ride cancelled", "booking cancelled"
    )

    private val RIDE_ARRIVING_DEST_KEYWORDS = listOf(
        "sap toi diem den", "sap den diem den", "da den diem den", "da toi diem den",
        "gan toi noi", "sap toi noi", "arriving at destination", "almost there"
    )

    private val RIDE_ON_TRIP_KEYWORDS = listOf(
        "chuyen di da bat dau", "dang tren chuyen", "dang di chuyen", "dang dua ban",
        "bat dau chuyen di", "len xe", "trip started", "on your way to", "heading to destination",
        "in progress", "enjoy your ride"
    )

    private val RIDE_DRIVER_ARRIVED_PICKUP_KEYWORDS = listOf(
        "tai xe da den", "tai xe da toi", "da den diem don", "da toi diem don",
        "dang cho ban", "cho ban tai", "driver has arrived", "has arrived at", "at pickup",
        "at pick-up", "waiting for you"
    )

    private val RIDE_DRIVER_COMING_KEYWORDS = listOf(
        "tai xe dang den", "tai xe dang toi", "dang den don", "dang toi don",
        "se den trong", "se toi trong", "con cach ban", "cach ban", "dang den diem don",
        "driver is on the way", "driver is arriving", "heading to pickup", "arriving in",
        "on the way to pick"
    )

    private val RIDE_CONFIRMED_KEYWORDS = listOf(
        "dang tim tai xe", "tim thay tai xe", "da tim thay tai xe", "da co tai xe",
        "tai xe da nhan", "da dat xe", "da xac nhan", "finding driver", "driver found",
        "booking confirmed", "ride confirmed"
    )

    // Delivery / food stage keywords
    private val DELIVERY_ARRIVING_KEYWORDS = listOf(
        "sap toi", "sap den", "da den noi", "da toi noi", "duoi sanh", "ra nhan hang",
        "vui long nhan", "shipper da den", "arriving", "has arrived", "outside"
    )

    private val DELIVERY_COMPLETED_KEYWORDS = listOf(
        "giao thanh cong", "da giao hang thanh cong", "da giao thanh cong", "da nhan duoc hang",
        "delivered", "order completed", "da huy don", "huy don"
    )

    private val DELIVERY_ON_THE_WAY_KEYWORDS = listOf(
        "dang giao", "dang tren duong", "tren duong giao", "dang den ban", "shipper dang",
        "tai xe dang giao", "buu ta dang giao", "on the way", "heading to", "in transit",
        "out for delivery"
    )

    private val DELIVERY_PREPARING_KEYWORDS = listOf(
        "dang chuan bi", "quan dang lam", "nha hang dang", "dang lam mon",
        "dang lay hang", "dang den lay", "dang dong goi", "cho lay hang",
        "kho phan loai", "trung chuyen", "preparing", "picking up", "packing"
    )

    private val DELIVERY_CONFIRMED_KEYWORDS = listOf(
        "da xac nhan", "da dat don", "da tiep nhan", "confirmed", "order confirmed"
    )

    private val ETA_REGEX = Regex("""(\d{1,3})\s*(?:phut|mins?|minutes?|\bp\b)""", RegexOption.IGNORE_CASE)
    private val DISTANCE_KM_REGEX = Regex("""(\d+(?:[.,]\d+)?)\s*km\b""", RegexOption.IGNORE_CASE)
    private val DISTANCE_M_REGEX = Regex("""(\d{2,4})\s*m\b""", RegexOption.IGNORE_CASE)

    // Supports Vietnamese motorbike & car plates:
    // 50N1-817.34, 59-X3 456.78, 59AA-123.45, 30A-123.45, 51G-98765, 50E-123.45, 29E1 12345
    private val VN_PLATE_REGEX = Regex(
        """(?<![A-Z0-9])(\d{2}[-\s]?[A-Z]{1,2}\d?[-\s.]?\d{3,5}(?:\.\d{2})?)(?![A-Z0-9])"""
    )

    private val DRIVER_AFTER_LABEL_REGEX = Regex(
        """(?:tài xế|shipper|driver)[:\s]+([\p{L}][\p{L}\s.'-]{1,32})""",
        RegexOption.IGNORE_CASE
    )
    private val DRIVER_BEFORE_PLATE_REGEX = Regex(
        """([\p{L}][\p{L}\s.'-]{2,32})\s*[\(\[•·-]\s*\d{2}[-\s]?[A-Z]{1,2}\d?[-\s.]?\d{3,5}"""
    )

    private val DRIVER_STOP_WORDS = setOf(
        "cua", "ban", "dang", "da", "se", "sap", "toi", "den", "giao", "don", "nhan",
        "is", "has", "will", "arriving", "on", "the", "way", "con", "cach"
    )

    fun profileForPackage(packageName: String): DeliveryAppProfile? {
        APP_PROFILES[packageName]?.let { return it }
        val lower = packageName.lowercase(Locale.ROOT)
        return when {
            lower.contains("shopeefood") || lower.contains("deliverynow") ->
                DeliveryAppProfile("ShopeeFood", 0xFFFF5722.toInt(), isRideOrFood = true)
            lower.contains("shopee") ->
                DeliveryAppProfile("Shopee", 0xFFFF5722.toInt(), isRideOrFood = false)
            lower.contains("grabtaxi") ->
                DeliveryAppProfile("Grab", 0xFF22C55E.toInt(), isRideOrFood = true, defaultKind = OrderKind.RIDE)
            lower.contains(".be.customer") ->
                DeliveryAppProfile("Be", 0xFFFBBF24.toInt(), isRideOrFood = true, defaultKind = OrderKind.RIDE)
            lower.contains("gsm.customer") || lower.contains("xanhsm") ->
                DeliveryAppProfile("Xanh SM", 0xFF22D3EE.toInt(), isRideOrFood = true, defaultKind = OrderKind.RIDE)
            else -> null
        }
    }

    fun isBackgroundServiceNoise(rawTitle: String?, rawBody: String?): Boolean {
        val combined = listOfNotNull(rawTitle?.trim(), rawBody?.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        if (combined.isEmpty()) return true
        val norm = normalizeVi(combined)
        val hasNoise = BACKGROUND_SERVICE_NOISE_KEYWORDS.any { norm.contains(it) }
        if (!hasNoise) return false

        // Only allow through if the notification ALSO carries real trip info (plate, ETA, or driver milestone)
        val hasRealPlate = extractLicensePlate(combined) != null
        val hasEta = ETA_REGEX.containsMatchIn(norm)
        val hasExplicitDriverUpdate = RIDE_DRIVER_COMING_KEYWORDS.any { norm.contains(it) } ||
            RIDE_DRIVER_ARRIVED_PICKUP_KEYWORDS.any { norm.contains(it) } ||
            DELIVERY_ON_THE_WAY_KEYWORDS.any { norm.contains(it) }
        return !hasRealPlate && !hasEta && !hasExplicitDriverUpdate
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

        // 1. Strictly drop background GPS / safety foreground services (e.g. Grab "Ứng dụng đang chạy ở chế độ nền")
        if (isBackgroundServiceNoise(title, body)) {
            return null
        }

        val combinedRaw = if (body.isNotEmpty() && !body.equals(title, ignoreCase = true)) {
            "$title $body"
        } else {
            title
        }
        val norm = normalizeVi(combinedRaw)

        // 2. Filter out marketing, vouchers, sales, games, rating/review reminders
        if (PROMO_SPAM_KEYWORDS.any { norm.contains(it) }) {
            return null
        }

        val plate = extractLicensePlate(combinedRaw)
        val hasEta = ETA_REGEX.containsMatchIn(norm)
        val hasOrderKeyword = ORDER_CONTEXT_KEYWORDS.any { norm.contains(it) }

        if (profile.requiresStrictOrderKeywords && !hasOrderKeyword) {
            return null
        }
        // Even for ongoing notifications, require real order/ride signal (prevents generic foreground services)
        if (!hasOrderKeyword && plate == null && !hasEta && progressMax <= 0) {
            return null
        }

        val kind = classifyOrderKind(norm, profile, plate)
        val (stage, stageProgress, statusLabel, badgeOverride) = classifyStageAndStatus(
            norm = norm,
            kind = kind,
            isOngoing = isOngoing,
            hasPlate = plate != null
        )

        val hasExplicitProgress = progressMax > 0 && progress in 0..progressMax
        val pct = if (hasExplicitProgress) {
            ((progress * 100) / progressMax).coerceIn(5, 100)
        } else {
            stageProgress
        }

        val driverName = extractDriverName(body) ?: extractDriverName(title) ?: extractDriverName(combinedRaw)
        val compactBadge = extractCompactBadge(
            norm = norm,
            kind = kind,
            stage = stage,
            pct = pct,
            hasExplicitProgress = hasExplicitProgress,
            badgeOverride = badgeOverride
        )

        val cleanTitle = title.ifEmpty { "${profile.displayName} · $statusLabel" }
        val cleanDetail = body.ifEmpty {
            listOfNotNull(driverName, plate, statusLabel).distinct().joinToString(" · ")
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
            contentIntent = contentIntent,
            orderKind = kind,
            driverName = driverName,
            statusLabel = statusLabel
        )
    }

    private fun classifyOrderKind(
        norm: String,
        profile: DeliveryAppProfile,
        plate: String?
    ): OrderKind {
        val hasRideCue = RIDE_CONTEXT_KEYWORDS.any { norm.contains(it) }
        val hasFoodDeliveryCue = FOOD_DELIVERY_KEYWORDS.any { norm.contains(it) }
        return when {
            hasFoodDeliveryCue && !hasRideCue -> OrderKind.DELIVERY
            hasRideCue -> OrderKind.RIDE
            profile.defaultKind == OrderKind.RIDE && (plate != null || !hasFoodDeliveryCue) -> OrderKind.RIDE
            else -> OrderKind.DELIVERY
        }
    }

    private data class StageResolution(
        val stage: DeliveryStage,
        val progressPercent: Int,
        val statusLabel: String,
        val badgeOverride: String? = null
    )

    private fun classifyStageAndStatus(
        norm: String,
        kind: OrderKind,
        isOngoing: Boolean,
        hasPlate: Boolean
    ): StageResolution {
        if (kind == OrderKind.RIDE) {
            return when {
                RIDE_COMPLETED_KEYWORDS.any { norm.contains(it) } ->
                    StageResolution(DeliveryStage.COMPLETED, 100, "Hoàn thành", "Đã xong")
                RIDE_ARRIVING_DEST_KEYWORDS.any { norm.contains(it) } ->
                    StageResolution(DeliveryStage.ARRIVING, 92, "Sắp tới nơi", "Tới nơi")
                RIDE_ON_TRIP_KEYWORDS.any { norm.contains(it) } ->
                    StageResolution(DeliveryStage.ON_THE_WAY, 78, "Đang trên chuyến", "Trên xe")
                RIDE_DRIVER_ARRIVED_PICKUP_KEYWORDS.any { norm.contains(it) } ->
                    StageResolution(DeliveryStage.PREPARING, 64, "Tài xế đã đến đón", "Đã đón")
                RIDE_DRIVER_COMING_KEYWORDS.any { norm.contains(it) } ->
                    StageResolution(DeliveryStage.PREPARING, 48, "Tài xế đang đến", "Đang đến")
                RIDE_CONFIRMED_KEYWORDS.any { norm.contains(it) } -> {
                    val found = norm.contains("tim thay") || norm.contains("da nhan") || norm.contains("da co tai xe") || hasPlate
                    StageResolution(
                        stage = if (found) DeliveryStage.PREPARING else DeliveryStage.CONFIRMED,
                        progressPercent = if (found) 40 else 20,
                        statusLabel = if (found) "Đã có tài xế" else "Đang tìm tài xế",
                        badgeOverride = if (found) "Đang đến" else "Tìm xe"
                    )
                }
                hasPlate || isOngoing ->
                    StageResolution(DeliveryStage.PREPARING, 48, "Tài xế đang đến", "Đang đến")
                else ->
                    StageResolution(DeliveryStage.CONFIRMED, 20, "Đang tìm tài xế", "Tìm xe")
            }
        }

        val stage = when {
            DELIVERY_COMPLETED_KEYWORDS.any { norm.contains(it) } -> DeliveryStage.COMPLETED
            DELIVERY_ARRIVING_KEYWORDS.any { norm.contains(it) } -> DeliveryStage.ARRIVING
            DELIVERY_ON_THE_WAY_KEYWORDS.any { norm.contains(it) } -> DeliveryStage.ON_THE_WAY
            DELIVERY_PREPARING_KEYWORDS.any { norm.contains(it) } -> DeliveryStage.PREPARING
            DELIVERY_CONFIRMED_KEYWORDS.any { norm.contains(it) } -> DeliveryStage.CONFIRMED
            isOngoing -> DeliveryStage.ON_THE_WAY
            else -> DeliveryStage.CONFIRMED
        }
        return StageResolution(stage, stage.defaultProgress, stage.labelFor(OrderKind.DELIVERY), null)
    }

    private fun extractCompactBadge(
        norm: String,
        kind: OrderKind,
        stage: DeliveryStage,
        pct: Int,
        hasExplicitProgress: Boolean,
        badgeOverride: String?
    ): String {
        if (stage == DeliveryStage.COMPLETED) return stage.pillFallbackFor(kind)

        ETA_REGEX.find(norm)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { mins ->
            if (mins in 1..180) return "${mins}p"
        }
        DISTANCE_KM_REGEX.find(norm)?.groupValues?.getOrNull(1)?.let { km ->
            return "${km.replace(',', '.')}km"
        }
        DISTANCE_M_REGEX.find(norm)?.groupValues?.getOrNull(1)?.let { meters ->
            return "${meters}m"
        }
        if (badgeOverride != null) return badgeOverride
        if (hasExplicitProgress) return "$pct%"
        return stage.pillFallbackFor(kind)
    }

    fun extractLicensePlate(raw: String): String? {
        val upper = raw.uppercase(Locale.US)
        for (match in VN_PLATE_REGEX.findAll(upper)) {
            val candidate = match.groupValues[1].trim().replace(Regex("""\s+"""), " ")
            val digitCount = candidate.count { it.isDigit() }
            val hasLetter = candidate.any { it in 'A'..'Z' }
            // Vietnamese plates always start with 2-digit province code (11..99) + 1-2 letters + 4-5 digits -> >= 6 digits
            val province = candidate.take(2).toIntOrNull() ?: 0
            if (hasLetter && province in 11..99 && digitCount in 6..8 && candidate.length in 7..13) {
                return candidate
            }
        }
        return null
    }

    fun extractDriverName(raw: String): String? {
        if (raw.isBlank()) return null

        // Strategy 1: Name right after "Tài xế / Shipper / Driver"
        val afterLabel = DRIVER_AFTER_LABEL_REGEX.find(raw)?.groupValues?.getOrNull(1)
        cleanDriverCandidate(afterLabel, trimFromStart = false)?.let { return it }

        // Strategy 2: Name right before "(50N1-817.34)" or "· 50N1-817.34"
        val beforePlate = DRIVER_BEFORE_PLATE_REGEX.find(raw)?.groupValues?.getOrNull(1)
        cleanDriverCandidate(beforePlate, trimFromStart = true)?.let { return it }

        return null
    }

    private fun cleanDriverCandidate(raw: String?, trimFromStart: Boolean): String? {
        val candidate = raw
            ?.trim()
            ?.trimEnd('.', ',', '-', ':', '•', '·')
            ?.trim()
            ?: return null
        val words = candidate.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        val kept = ArrayList<String>(4)
        if (trimFromStart) {
            // Walk backwards from right before the plate, stopping at stop-words/labels/digits
            for (i in words.lastIndex downTo 0) {
                val w = words[i]
                val wNorm = normalizeVi(w)
                if (wNorm in DRIVER_STOP_WORDS || wNorm == "tai" || wNorm == "xe" || wNorm == "shipper" || wNorm == "driver") {
                    break
                }
                if (w.any { it.isDigit() }) break
                kept.add(0, w)
                if (kept.size >= 4) break
            }
        } else {
            for (w in words) {
                val wNorm = normalizeVi(w)
                if (wNorm in DRIVER_STOP_WORDS) break
                if (w.any { it.isDigit() }) break
                kept.add(w)
                if (kept.size >= 4) break
            }
        }
        val cleaned = kept.joinToString(" ").trim()
        return cleaned.takeIf { it.length in 3..34 && kept.size >= 2 }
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
 * Merges consecutive updates from the same app so extracted license plates & driver names
 * persist smoothly when Grab / Be / Xanh SM send shorter follow-up ETA notifications.
 */
object DeliveryTrackerStore {

    private const val STALE_NON_ONGOING_MS = 45 * 60 * 1000L
    private const val COMPLETED_RETENTION_MS = 35 * 1000L
    private const val DEMO_KEY = "demo_grab_ride"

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

        // Preserve previously extracted license plate & driver name for the same active trip/order
        val previousSamePkg = orders.values
            .filter { it.packageName == packageName && !it.isDemo && it.stage != DeliveryStage.COMPLETED }
            .maxByOrNull { it.updatedAtMs }

        val merged = if (previousSamePkg != null && parsed.stage != DeliveryStage.COMPLETED) {
            val mergedPlate = parsed.licensePlate ?: previousSamePkg.licensePlate
            val mergedDriver = parsed.driverName ?: previousSamePkg.driverName
            val mergedKind = if (previousSamePkg.orderKind == OrderKind.RIDE && parsed.licensePlate == null && previousSamePkg.licensePlate != null) {
                OrderKind.RIDE
            } else {
                parsed.orderKind
            }
            parsed.copy(
                licensePlate = mergedPlate,
                driverName = mergedDriver,
                orderKind = mergedKind,
                contentIntent = parsed.contentIntent ?: previousSamePkg.contentIntent
            )
        } else {
            parsed
        }

        // Keep at most one active card per package (replace older cards from the same app)
        val staleKeys = orders.values
            .filter { it.packageName == packageName && !it.isDemo && it.key != key }
            .map { it.key }
        staleKeys.forEach { orders.remove(it) }

        orders[key] = merged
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
            packageName = "com.grabtaxi.passenger",
            appName = "Grab",
            accentColor = 0xFF22C55E.toInt(),
            title = "Tài xế Nguyễn Chí Khải đang đến",
            detail = "Honda AirBlade 125 · Đón tại 22/24 Đường Số 8",
            stage = DeliveryStage.PREPARING,
            progressPercent = 48,
            compactBadge = "4p",
            licensePlate = "50N1-817.34",
            isOngoing = false,
            updatedAtMs = nowMs,
            contentIntent = null,
            isDemo = true,
            orderKind = OrderKind.RIDE,
            driverName = "Nguyễn Chí Khải",
            statusLabel = "Tài xế đang đến"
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
