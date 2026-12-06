package com.thaitrungtin.docthongbao.core

import com.thaitrungtin.docthongbao.data.AppPriority
import com.thaitrungtin.docthongbao.data.BankReadStyle
import com.thaitrungtin.docthongbao.data.ImportantReadMode

data class BankSpeechConfig(
    val enabled: Boolean = true,
    val style: BankReadStyle = BankReadStyle.AMOUNT_WITH_APP,
    val onlyIncoming: Boolean = false,
    val skipPromos: Boolean = false
)

data class NotificationPayload(
    val packageName: String,
    val rawAppName: String,
    val customAlias: String?,
    val title: String?,
    val text: String?,
    val category: String?,
    val hasMessagingStyle: Boolean = false
)

object NotificationFormatter {

    private const val MAX_TITLE_CHARS = 80
    private const val MAX_BODY_CHARS = 450

    private val URL_REGEX = Regex("""https?://\S+|www\.\S+""", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE_REGEX = Regex("""\s+""")
    private val TRAILING_COUNT_REGEX = Regex("""\s*\(\d+\s*(tin nhắn|messages?|new)?\)\s*$""", RegexOption.IGNORE_CASE)
    private val NON_SENDER_PHRASES = listOf(
        "tin nhắn mới",
        "cuộc trò chuyện",
        "thông báo",
        "cuộc gọi",
        "đang gọi",
        "new message",
        "missed call",
        "messages from",
        "biến động số dư",
        "giao dịch",
        "mã xác thực",
        "otp"
    )

    val MESSAGING_PACKAGES: Set<String> = setOf(
        "com.zing.zalo",
        "com.facebook.orca",
        "com.facebook.mlite",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.viber.voip",
        "jp.naver.line.android",
        "com.discord",
        "org.thoughtcrime.securesms",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.android.mms",
        "com.miui.mms",
        "com.oppo.mms",
        "com.coloros.mms",
        "com.instagram.android",
        "com.microsoft.teams",
        "com.Slack",
        "com.skype.raider",
        "com.google.android.apps.dynamite"
    )

    /**
     * Formats the exact Vietnamese phrase to be spoken aloud.
     * Separates dedicated Bank & E-Wallet transaction rules from general app rules.
     * Returns null if muted or filtered by bank promo/incoming-only rules.
     */
    fun formatSpeech(
        payload: NotificationPayload,
        priority: AppPriority,
        importantReadMode: ImportantReadMode,
        perAppReadOverride: ImportantReadMode? = null,
        bankConfig: BankSpeechConfig = BankSpeechConfig(),
        explicitlyMuted: Boolean = false
    ): String? {
        if (explicitlyMuted || priority == AppPriority.MUTED) return null

        val appName = resolveSpokenAppName(payload.rawAppName, payload.customAlias)

        // Strict Option B rule: NORMAL always speaks brief "Thông báo từ <App>" for ALL apps (including banks).
        if (priority == AppPriority.NORMAL) {
            return "Thông báo từ $appName"
        }

        // IMPORTANT apps: detailed mode (dedicated Bank rules for bank/wallet apps, general rules for others)
        val cleanTitle = cleanTitle(payload.title, appName)
        val cleanBody = cleanBody(payload.text, cleanTitle)

        val isBankApp = BankNotificationParser.isKnownBankPackage(payload.packageName)
        val isBankTx = BankNotificationParser.looksLikeBankTransaction(
            payload.packageName,
            payload.title,
            payload.text
        )

        // 1. Dedicated Bank & E-Wallet rule path (applies at IMPORTANT priority)
        if (bankConfig.enabled && isBankTx &&
            perAppReadOverride != ImportantReadMode.TITLE_ONLY &&
            perAppReadOverride != ImportantReadMode.SENDER_MESSAGE
        ) {
            if (bankConfig.onlyIncoming && BankNotificationParser.isDebitTransaction(payload.title, payload.text)) {
                return null
            }
            val effectiveBankStyle = when (perAppReadOverride) {
                ImportantReadMode.BANK_AMOUNT_ONLY -> BankReadStyle.AMOUNT_ONLY
                ImportantReadMode.BANK_AMOUNT_WITH_APP -> BankReadStyle.AMOUNT_WITH_APP
                ImportantReadMode.BANK_SMART -> BankReadStyle.AMOUNT_AND_NOTE
                ImportantReadMode.TITLE_AND_BODY -> BankReadStyle.FULL_BODY
                else -> bankConfig.style
            }
            return formatByBankStyle(
                appName = appName,
                rawTitle = payload.title,
                rawBody = payload.text,
                cleanTitle = cleanTitle,
                cleanBody = cleanBody,
                style = effectiveBankStyle
            )
        }

        // Skip bank/e-wallet promotional spam when bank section is enabled & skipPromos is ON
        if (bankConfig.enabled && bankConfig.skipPromos && isBankApp && !isBankTx && perAppReadOverride == null) {
            return null
        }

        // 2. General Important apps path (Zalo, Messenger, SMS, etc.)
        val effectiveMode = perAppReadOverride ?: importantReadMode
        return when (effectiveMode) {
            ImportantReadMode.SENDER_MESSAGE -> formatImportantSender(
                appName = appName,
                cleanTitle = cleanTitle,
                cleanBody = cleanBody,
                isMessaging = isMessagingNotification(payload)
            )
            ImportantReadMode.TITLE_ONLY -> {
                if (cleanTitle.isNotEmpty()) "$appName: $cleanTitle"
                else "Thông báo từ $appName"
            }
            ImportantReadMode.TITLE_AND_BODY -> formatImportantWithBody(
                appName = appName,
                cleanTitle = cleanTitle,
                cleanBody = BankNotificationParser.normalizeCurrencyForTts(cleanBody)
            )
            ImportantReadMode.BANK_SMART -> formatBankMode(
                appName = appName,
                rawTitle = payload.title,
                rawBody = payload.text,
                cleanTitle = cleanTitle,
                cleanBody = cleanBody,
                style = BankNotificationParser.BankStyle.AMOUNT_AND_NOTE
            )
            ImportantReadMode.BANK_AMOUNT_ONLY -> formatBankMode(
                appName = appName,
                rawTitle = payload.title,
                rawBody = payload.text,
                cleanTitle = cleanTitle,
                cleanBody = cleanBody,
                style = BankNotificationParser.BankStyle.AMOUNT_ONLY
            )
            ImportantReadMode.BANK_AMOUNT_WITH_APP -> formatBankMode(
                appName = appName,
                rawTitle = payload.title,
                rawBody = payload.text,
                cleanTitle = cleanTitle,
                cleanBody = cleanBody,
                style = BankNotificationParser.BankStyle.AMOUNT_WITH_APP
            )
        }
    }

    private fun formatByBankStyle(
        appName: String,
        rawTitle: String?,
        rawBody: String?,
        cleanTitle: String,
        cleanBody: String,
        style: BankReadStyle
    ): String {
        return when (style) {
            BankReadStyle.AMOUNT_ONLY -> formatBankMode(
                appName, rawTitle, rawBody, cleanTitle, cleanBody, BankNotificationParser.BankStyle.AMOUNT_ONLY
            )
            BankReadStyle.AMOUNT_WITH_APP -> formatBankMode(
                appName, rawTitle, rawBody, cleanTitle, cleanBody, BankNotificationParser.BankStyle.AMOUNT_WITH_APP
            )
            BankReadStyle.AMOUNT_AND_NOTE -> formatBankMode(
                appName, rawTitle, rawBody, cleanTitle, cleanBody, BankNotificationParser.BankStyle.AMOUNT_AND_NOTE
            )
            BankReadStyle.FULL_BODY -> formatImportantWithBody(
                appName = appName,
                cleanTitle = cleanTitle,
                cleanBody = BankNotificationParser.normalizeCurrencyForTts(cleanBody)
            )
        }
    }

    fun resolveSpokenAppName(rawAppName: String, customAlias: String?): String {
        val alias = customAlias?.trim().orEmpty()
        if (alias.isNotEmpty()) return cleanCommonText(alias)
        return cleanAppName(rawAppName)
    }

    /**
     * Strips verbose Play Store taglines such as "FPT Play - Truyền hình & Phim" -> "FPT Play"
     * or "Shopee: Siêu sale" -> "Shopee".
     */
    fun cleanAppName(rawAppName: String): String {
        var name = cleanCommonText(rawAppName)
        if (name.isEmpty()) return "ứng dụng"

        val separators = listOf(" - ", " – ", " — ", " | ", ": ")
        for (sep in separators) {
            val idx = name.indexOf(sep)
            if (idx >= 2) {
                name = name.substring(0, idx).trim()
                break
            }
        }
        return name.ifEmpty { "ứng dụng" }
    }

    fun cleanTitle(rawTitle: String?, spokenAppName: String): String {
        if (rawTitle.isNullOrBlank()) return ""
        var title = cleanCommonText(rawTitle)
        title = TRAILING_COUNT_REGEX.replace(title, "").trim()

        // Strip redundant leading "<AppName>:" or "<AppName> -" so TTS doesn't repeat the app name.
        val lowerTitle = title.lowercase()
        val lowerApp = spokenAppName.lowercase()
        if (lowerTitle == lowerApp) return ""
        for (sep in listOf(":", "-", "–", "|")) {
            val prefix = "$lowerApp$sep"
            if (lowerTitle.startsWith(prefix)) {
                title = title.substring(prefix.length).trim()
                break
            }
        }
        return truncateAtWord(title, MAX_TITLE_CHARS)
    }

    fun cleanBody(rawBody: String?, cleanTitle: String): String {
        if (rawBody.isNullOrBlank()) return ""
        var body = cleanCommonText(rawBody)
        if (body.isEmpty()) return ""

        if (cleanTitle.isNotEmpty() && body.equals(cleanTitle, ignoreCase = true)) {
            return ""
        }
        return truncateAtWord(body, MAX_BODY_CHARS)
    }

    private fun formatImportantSender(
        appName: String,
        cleanTitle: String,
        cleanBody: String,
        isMessaging: Boolean
    ): String {
        val missedCallLabel = detectMissedCallType(cleanTitle, cleanBody)
        if (missedCallLabel != null) {
            return when {
                cleanTitle.isEmpty() -> "$appName: $missedCallLabel"
                looksLikeNonSenderPhrase(cleanTitle) -> "$appName: $cleanTitle"
                else -> "$appName: $cleanTitle, $missedCallLabel"
            }
        }
        if (cleanTitle.isEmpty()) {
            return "Thông báo quan trọng từ $appName"
        }
        if (isMessaging && !looksLikeNonSenderPhrase(cleanTitle)) {
            return "$appName: $cleanTitle vừa gửi tin nhắn"
        }
        return "$appName: $cleanTitle"
    }

    private fun detectMissedCallType(title: String, body: String): String? {
        val lower = "$title $body".lowercase()
        val isMissedCall = lower.contains("cuộc gọi nhỡ") ||
            lower.contains("nhỡ cuộc gọi") ||
            lower.contains("nhỡ một cuộc gọi") ||
            lower.contains("bỏ lỡ cuộc gọi") ||
            lower.contains("bỏ lỡ một cuộc gọi") ||
            lower.contains("cuộc gọi thoại nhỡ") ||
            lower.contains("cuộc gọi video nhỡ") ||
            lower.contains("gọi nhỡ") ||
            lower.contains("missed call") ||
            lower.contains("missed a call") ||
            lower.contains("missed voice call") ||
            lower.contains("missed audio call") ||
            lower.contains("missed video call") ||
            lower.contains("missed a video")
        if (!isMissedCall) return null

        return if (lower.contains("video")) {
            "đã nhỡ cuộc gọi video"
        } else {
            "đã nhỡ cuộc gọi thoại"
        }
    }

    private fun formatImportantWithBody(
        appName: String,
        cleanTitle: String,
        cleanBody: String
    ): String {
        val normTitle = BankNotificationParser.normalizeCurrencyForTts(cleanTitle)
        return when {
            normTitle.isNotEmpty() && cleanBody.isNotEmpty() -> "$appName: $normTitle. $cleanBody"
            normTitle.isNotEmpty() -> "$appName: $normTitle"
            cleanBody.isNotEmpty() -> "$appName: $cleanBody"
            else -> "Thông báo quan trọng từ $appName"
        }
    }

    private fun formatBankMode(
        appName: String,
        rawTitle: String?,
        rawBody: String?,
        cleanTitle: String,
        cleanBody: String,
        style: BankNotificationParser.BankStyle
    ): String {
        val parsed = BankNotificationParser.formatBankSpeech(appName, rawTitle, rawBody, style)
        if (parsed != null) return parsed

        // Fallback if this bank alert has no monetary amount: still strip total balance & normalize currency.
        val safeBody = BankNotificationParser.normalizeCurrencyForTts(
            BankNotificationParser.stripBalanceForPrivacy(cleanBody)
        )
        return formatImportantWithBody(appName, cleanTitle, safeBody)
    }

    private fun isMessagingNotification(payload: NotificationPayload): Boolean {
        if (payload.hasMessagingStyle) return true
        if (payload.category == "msg") return true
        return payload.packageName in MESSAGING_PACKAGES
    }

    private fun looksLikeNonSenderPhrase(title: String): Boolean {
        val lower = title.lowercase()
        return NON_SENDER_PHRASES.any { lower.contains(it) }
    }

    private fun cleanCommonText(input: String): String {
        var s = URL_REGEX.replace(input, "")
        // Strip emoji / decorative symbols (Unicode surrogate pairs & symbol ranges) while keeping
        // full Vietnamese Latin letters, digits, and basic punctuation.
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val charCount = Character.charCount(cp)
            val type = Character.getType(cp)
            val keep = cp < 0x10000 &&
                type != Character.OTHER_SYMBOL.toInt() &&
                type != Character.FORMAT.toInt() &&
                type != Character.PRIVATE_USE.toInt() &&
                type != Character.SURROGATE.toInt()
            if (keep) {
                sb.appendCodePoint(cp)
            } else {
                sb.append(' ')
            }
            i += charCount
        }
        s = MULTI_SPACE_REGEX.replace(sb.toString(), " ").trim()
        return s.trim('-', '•', '·', '*', '~')
    }

    private fun truncateAtWord(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val cut = text.substring(0, maxChars)
        val lastSpace = cut.lastIndexOf(' ')
        return if (lastSpace >= maxChars / 2) cut.substring(0, lastSpace).trim() else cut.trim()
    }
}
