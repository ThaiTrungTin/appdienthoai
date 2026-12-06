package com.thaitrungtin.docthongbao.core

/**
 * Parses Vietnamese bank & e-wallet balance-change notifications (VCB, MB Bank, Techcombank,
 * BIDV, VietinBank, ACB, TPBank, VPBank, Agribank, Sacombank, MoMo, ZaloPay, etc.) into
 * crisp spoken Vietnamese while hiding total balance and raw account/reference noise.
 */
object BankNotificationParser {

    // Matches signed amounts like "+250,000 VND", "- 120.000đ", "+1,500,000VNĐ", "+85.000 d"
    private val SIGNED_AMOUNT_REGEX = Regex(
        """([+-])\s*(\d{1,3}(?:[.,]\d{3})+|\d{4,})\s*(?:VND|VNĐ|đ|d(?![\p{L}\p{N}]))?""",
        RegexOption.IGNORE_CASE
    )

    // Matches unsigned credit/debit verb patterns like "nhận được 200.000đ", "thanh toán 50,000 VND"
    private val VERB_AMOUNT_REGEX = Regex(
        """(nhận được|vừa nhận|được cộng|chuyển vào|nạp thành công|thanh toán|đã chuyển|bị trừ|chi tiêu)\s+(?:tiền\s+)?(\d{1,3}(?:[.,]\d{3})+|\d{4,})\s*(?:VND|VNĐ|đồng|đ)?(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )

    // Matches transfer note/memo sections like "ND: ...", "Nội dung: ...", "Lời nhắn: ...", "Ref ..."
    private val NOTE_REGEX = Regex(
        """(?:nội dung(?:\s+chuyển tiền|\s+giao dịch)?|nd|lời nhắn|ghi chú|content|remark|mô tả)\s*[:\-]\s*(.+)""",
        RegexOption.IGNORE_CASE
    )

    // Matches VCB-style reference memo: "Ref MBVCB.123456.7890.NGUYEN VAN A chuyen tien"
    private val REF_MEMO_REGEX = Regex(
        """\bref\b\s*[:.]?\s*(?:[A-Z0-9._-]{6,}\.)+(.+)""",
        RegexOption.IGNORE_CASE
    )

    // Matches sender phrase in wallet notifications like "từ Nguyễn Văn A"
    private val WALLET_FROM_REGEX = Regex(
        """\btừ\s+([^\n.,;|]{2,40})""",
        RegexOption.IGNORE_CASE
    )

    // Stops memo capture before trailing balance/time/footer segments
    private val TRAILING_SEGMENT_REGEX = Regex(
        """\s*(?:\||\.?\s*(?:số dư|sd\b|số tiền còn lại|thời gian|lúc\s+\d|vào lúc|mã gd|mã giao dịch|trace|ft\d)).*$""",
        RegexOption.IGNORE_CASE
    )

    // Strips noisy leading bank transfer codes (e.g. "FT2434198234 ", "MBVCB.12345. ")
    private val LEADING_CODE_REGEX = Regex(
        """^(?:(?:FT|IBFT|MBVCB|VCB|GD|TRACE|REF)[A-Z0-9._-]{4,}[\s.;:\-]+)+""",
        RegexOption.IGNORE_CASE
    )

    // Strips balance clauses in fallback mode so total balance isn't leaked aloud
    private val BALANCE_CLAUSE_REGEX = Regex(
        """(?:số dư(?:\s+hiện tại|\s+mới|\s+khả dụng|\s+cuối)?|sd)\s*[:\-]?\s*[+-]?\s*\d[\d.,]*\s*(?:VND|VNĐ|đ|đồng)?""",
        RegexOption.IGNORE_CASE
    )

    // Normalizes currency for natural Vietnamese TTS pronunciation
    private val CURRENCY_TOKEN_REGEX = Regex(
        """([+-])?\s*(\d{1,3}(?:,\d{3})+|\d{1,3}(?:\.\d{3})+|\d{4,})\s*(VND|VNĐ|đ)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )

    private const val MAX_NOTE_CHARS = 120

    /**
     * Attempts to build a crisp spoken summary for a bank/wallet notification.
     * Returns null if no monetary amount was found (caller can fall back to general formatting).
     */
    fun formatBankSpeech(
        appName: String,
        rawTitle: String?,
        rawBody: String?
    ): String? {
        val title = rawTitle?.trim().orEmpty()
        val body = rawBody?.trim().orEmpty()
        val combined = listOf(title, body).filter { it.isNotEmpty() }.joinToString(". ")
        if (combined.isEmpty()) return null

        val amount = extractAmount(title, body) ?: return null
        val direction = if (amount.isCredit) "Cộng" else "Trừ"
        val spokenAmount = formatVietnameseNumber(amount.digits)

        val note = extractTransferNote(body) ?: extractTransferNote(title)
        val rawSender = extractWalletSender(combined)
        val sender = rawSender?.takeIf { s ->
            note == null || !note.contains(s, ignoreCase = true)
        }

        return buildString {
            append(appName)
            append(": ")
            append(direction)
            append(' ')
            append(spokenAmount)
            append(" đồng")
            if (!sender.isNullOrEmpty()) {
                append(" từ ")
                append(sender)
            }
            if (!note.isNullOrEmpty()) {
                append(". Nội dung: ")
                append(note)
            }
        }
    }

    /**
     * Normalizes Vietnamese currency amounts in full-text reading mode so TTS says
     * "cộng 250.000 đồng" cleanly instead of spelling "V N D".
     */
    fun normalizeCurrencyForTts(text: String): String {
        return CURRENCY_TOKEN_REGEX.replace(text) { match ->
            val sign = match.groupValues[1]
            val number = formatVietnameseNumber(match.groupValues[2])
            val prefix = when (sign) {
                "+" -> "cộng "
                "-" -> "trừ "
                else -> ""
            }
            "$prefix$number đồng"
        }
    }

    fun stripBalanceForPrivacy(text: String): String {
        return BALANCE_CLAUSE_REGEX.replace(text, "").replace(Regex("""\s{2,}"""), " ").trim()
    }

    private data class ParsedAmount(val isCredit: Boolean, val digits: String)

    private fun extractAmount(title: String, body: String): ParsedAmount? {
        // 1. Check signed amount in title first (e.g., Techcombank "+ 350,000 VND")
        findSignedAmount(title)?.let { return it }
        // 2. Check signed amount in body (skip balance clauses so we never pick total balance)
        val bodyNoBalance = BALANCE_CLAUSE_REGEX.replace(body, " ")
        findSignedAmount(bodyNoBalance)?.let { return it }
        // 3. Check Vietnamese verb phrases ("nhận được 200.000đ", "thanh toán 50,000 VND")
        val combinedNoBalance = "$title. $bodyNoBalance"
        VERB_AMOUNT_REGEX.find(combinedNoBalance)?.let { m ->
            val verb = m.groupValues[1].lowercase()
            val num = m.groupValues[2]
            val isCredit = verb.contains("nhận") ||
                verb.contains("cộng") ||
                verb.contains("vào") ||
                verb.contains("nạp")
            return ParsedAmount(isCredit = isCredit, digits = num)
        }
        return null
    }

    private fun findSignedAmount(text: String): ParsedAmount? {
        if (text.isEmpty()) return null
        val match = SIGNED_AMOUNT_REGEX.find(text) ?: return null
        val sign = match.groupValues[1]
        val digits = match.groupValues[2]
        return ParsedAmount(isCredit = sign == "+", digits = digits)
    }

    private fun extractTransferNote(text: String): String? {
        if (text.isEmpty()) return null

        val rawNote = NOTE_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?: REF_MEMO_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?: return null

        var cleaned = TRAILING_SEGMENT_REGEX.replace(rawNote, "")
        cleaned = LEADING_CODE_REGEX.replace(cleaned, "")
        cleaned = cleaned.replace('|', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '.', '-', ':', ';', ',')

        if (cleaned.length < 2) return null
        if (cleaned.length > MAX_NOTE_CHARS) {
            val cut = cleaned.substring(0, MAX_NOTE_CHARS)
            val space = cut.lastIndexOf(' ')
            cleaned = if (space >= MAX_NOTE_CHARS / 2) cut.substring(0, space).trim() else cut.trim()
        }
        return cleaned
    }

    private fun extractWalletSender(text: String): String? {
        val match = WALLET_FROM_REGEX.find(text) ?: return null
        val sender = match.groupValues[1].trim()
        // Ignore phrases like "từ tài khoản..." or "từ 06/12"
        val lower = sender.lowercase()
        if (lower.startsWith("tài khoản") || lower.startsWith("tk ") || sender.first().isDigit()) {
            return null
        }
        return sender
    }

    /**
     * Converts "250,000" or "250000" into dot-grouped "250.000", which Google vi-VN TTS
     * reads cleanly as "hai trăm năm mươi nghìn".
     */
    private fun formatVietnameseNumber(raw: String): String {
        val digitsOnly = raw.filter { it.isDigit() }
        if (digitsOnly.length <= 3) return digitsOnly
        val sb = StringBuilder()
        var count = 0
        for (i in digitsOnly.length - 1 downTo 0) {
            if (count > 0 && count % 3 == 0) sb.append('.')
            sb.append(digitsOnly[i])
            count++
        }
        return sb.reverse().toString()
    }
}
