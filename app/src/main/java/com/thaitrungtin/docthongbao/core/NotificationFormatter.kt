package com.thaitrungtin.docthongbao.core

import com.thaitrungtin.docthongbao.data.AppPriority
import com.thaitrungtin.docthongbao.data.ImportantReadMode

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
     * Returns null if priority is MUTED.
     */
    fun formatSpeech(
        payload: NotificationPayload,
        priority: AppPriority,
        importantReadMode: ImportantReadMode
    ): String? {
        if (priority == AppPriority.MUTED) return null

        val appName = resolveSpokenAppName(payload.rawAppName, payload.customAlias)
        if (priority == AppPriority.NORMAL) {
            return "Thông báo từ $appName"
        }

        val cleanTitle = cleanTitle(payload.title, appName)
        val cleanBody = cleanBody(payload.text, cleanTitle)

        return when (importantReadMode) {
            ImportantReadMode.SENDER_MESSAGE -> {
                // Auto-detect bank/e-wallet balance notifications on any Important app so the user
                // hears a short, clean money alert immediately (no long transfer text, no balance leak).
                if (BankNotificationParser.looksLikeBankTransaction(
                        payload.packageName,
                        payload.title,
                        payload.text
                    )
                ) {
                    BankNotificationParser.formatBankSpeech(
                        appName = appName,
                        rawTitle = payload.title,
                        rawBody = payload.text,
                        style = BankNotificationParser.BankStyle.AMOUNT_WITH_APP
                    ) ?: formatImportantSender(
                        appName = appName,
                        cleanTitle = cleanTitle,
                        isMessaging = isMessagingNotification(payload)
                    )
                } else {
                    formatImportantSender(
                        appName = appName,
                        cleanTitle = cleanTitle,
                        isMessaging = isMessagingNotification(payload)
                    )
                }
            }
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
        isMessaging: Boolean
    ): String {
        if (cleanTitle.isEmpty()) {
            return "Thông báo quan trọng từ $appName"
        }
        if (isMessaging && !looksLikeNonSenderPhrase(cleanTitle)) {
            return "$appName: $cleanTitle vừa gửi tin nhắn"
        }
        return "$appName: $cleanTitle"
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
