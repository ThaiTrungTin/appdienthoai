package com.thaitrungtin.docthongbao.core

/**
 * Parses Vietnamese bank & e-wallet balance-change notifications (VCB, VIB/MyVIB 2.0, MB Bank,
 * Techcombank, BIDV, VietinBank, ACB, TPBank, VPBank, Agribank, Sacombank, MoMo, ZaloPay, etc.)
 * into clean spoken Vietnamese with multiple verbosity levels while hiding total account balance.
 */
object BankNotificationParser {

    enum class BankStyle {
        /** "Bạn đã nhận 10.000 đồng" / "Tài khoản trừ 10.000 đồng" */
        AMOUNT_ONLY,

        /** "VCB: Bạn đã nhận 10.000 đồng" / "VCB: Đã trừ 10.000 đồng" */
        AMOUNT_WITH_APP,

        /** "VCB: Bạn đã nhận 10.000 đồng. Nội dung: ..." */
        AMOUNT_AND_NOTE
    }

    val BANK_PACKAGES: Set<String> = setOf(
        "com.VCB",
        "com.vietcombank.digibank",
        "vn.com.vietcombank.digibank",
        "com.vib.myvib2",
        "com.vn.vib.mobileapp",
        "com.vib.myvib",
        "com.mbmobile",
        "com.mbbank.biz",
        "vn.com.techcombank.bb.app",
        "com.techcombank.business",
        "com.vnpay.bidv",
        "com.bidv.smartbanking",
        "com.vietinbank.ipay",
        "com.vnpay.vietinbank",
        "com.vnpay.Agribank3g",
        "com.agribank.plus",
        "mobile.acb.com.vn",
        "vn.com.acb.one",
        "com.vnpay.vpbankonline",
        "com.vpbank.neo",
        "com.tpb.mb.gprsandroid",
        "com.tpb.livebank",
        "com.sacombank.ewallet",
        "com.sacombank.mpay",
        "vn.shb.mbanking",
        "com.vnpay.hdbank",
        "vn.com.ocb.awe",
        "vn.com.seabank.mb1",
        "com.bvb.ibanking",
        "com.vnpay.eximbank",
        "com.vnpay.namabank",
        "com.vnpay.abbank",
        "com.lpbank.lpb24h",
        "com.msb.mbank",
        "vn.com.msb.mobile",
        "com.mservice.momotransfer",
        "vn.com.vng.zalopay",
        "vn.vnpay.wallet",
        "com.beeasy.toppay",
        "vn.cake.android",
        "io.lifestyle.plus",
        "com.timo.vn",
        "com.viettel.viettelpay",
        "com.bplus.vtpay"
    )

    private val BANK_KEYWORDS = listOf(
        "biến động số dư",
        "biến động tài khoản",
        "số dư tk",
        "số dư tài khoản",
        "thông báo vcb",
        "thông báo vib",
        "thông báo biến động",
        "số dư hiện tại",
        "số dư mới",
        "nhận tiền thành công",
        "nhận được tiền",
        "chuyển khoản",
        "giao dịch thành công",
        "ghi có",
        "ghi nợ"
    )

    private val CREDIT_KEYWORDS = listOf(
        "nhận", "cộng", "tăng", "ghi có", "chuyển vào", "nạp tiền", "nạp thành công", "hoàn tiền", "credit"
    )

    private val DEBIT_KEYWORDS = listOf(
        "trừ", "giảm", "ghi nợ", "thanh toán", "đã chuyển", "chuyển đi", "rút tiền", "chi tiêu", "mua hàng", "debit"
    )

    // Signed amount: "+2,000 VND", "- 120.000đ", "+10,000 VNĐ", "VND +10,000"
    private val SIGNED_AMOUNT_UNIT_AFTER_REGEX = Regex(
        """([+-])\s*(\d{1,3}(?:[.,]\d{3})+|\d+)\s*(?:VND|VNĐ|đồng|đ|d(?![\p{L}\p{N}]))""",
        RegexOption.IGNORE_CASE
    )
    private val SIGNED_AMOUNT_UNIT_BEFORE_REGEX = Regex(
        """(?:VND|VNĐ|đ)\s*([+-])\s*(\d{1,3}(?:[.,]\d{3})+|\d+)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
    private val SIGNED_AMOUNT_PLAIN_REGEX = Regex(
        """([+-])\s*(\d{1,3}(?:[.,]\d{3})+|\d{4,})(?![\p{L}\p{N}])"""
    )

    // Verb before amount: "vừa tăng 10,000 VND", "tăng thêm VND 50,000", "nhận được 200.000đ", "ghi có 100,000 VND", "vừa giảm 20,000 VND"
    private val VERB_AMOUNT_REGEX = Regex(
        """(nhận được|vừa nhận|đã nhận|nhận tiền|nhận|được cộng|cộng thêm|cộng|vừa tăng|tăng thêm|tăng|ghi có|chuyển vào|nạp thành công|nạp tiền|vừa giảm|giảm|ghi nợ|bị trừ|đã trừ|trừ|thanh toán|đã chuyển|chuyển đi|rút tiền|rút|chi tiêu)\s+(?:(?:số tiền|khoản tiền|tiền|chuyển khoản|thêm|vào|tài khoản|tk)\s+){0,3}(?:(?:VND|VNĐ)\s*)?(\d{1,3}(?:[.,]\d{3})+|\d+)(?:\s*(?:VND|VNĐ|đồng|đ|d(?![\p{L}\p{N}])))?""",
        RegexOption.IGNORE_CASE
    )

    // Labelled amount fallback (common in VIB / ACB / VPBank): "Số tiền: 50,000 VND", "GD: 100,000 VND", "PS: 50.000đ"
    private val LABELLED_AMOUNT_REGEX = Regex(
        """(?:số tiền(?:\s+giao dịch|\s+chuyển)?|giá trị(?:\s+giao dịch)?|biến động|giao dịch|gd|ps|amount)\s*[:\-]\s*(?:(?:VND|VNĐ)\s*)?([+-])?\s*(\d{1,3}(?:[.,]\d{3})+|\d+)\s*(?:VND|VNĐ|đồng|đ)?(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )

    // Last-resort currency token in a confirmed bank alert (after stripping balance clauses): "10,000 VND" or "VND 10,000"
    private val ANY_CURRENCY_AFTER_REGEX = Regex(
        """(\d{1,3}(?:[.,]\d{3})+|\d{3,})\s*(?:VND|VNĐ|đồng|đ)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
    private val ANY_CURRENCY_BEFORE_REGEX = Regex(
        """(?:VND|VNĐ)\s*(\d{1,3}(?:[.,]\d{3})+|\d{3,})(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )

    // Matches transfer note/memo sections like "ND: ...", "Nội dung: ...", "Lời nhắn: ..."
    private val NOTE_REGEX = Regex(
        """(?:nội dung(?:\s+chuyển tiền|\s+giao dịch)?|nd|lời nhắn|ghi chú|content|remark|mô tả)\s*[:\-]\s*(.+)""",
        RegexOption.IGNORE_CASE
    )

    // Matches VCB-style reference memo with or without "Ref"
    private val REF_MEMO_REGEX = Regex(
        """(?:\bref\b\s*[:.]?\s*)?(?:MBVCB|VCB|IBFT|NAPAS)[A-Z0-9._-]*\.\d{3,}\.(.+)""",
        RegexOption.IGNORE_CASE
    )

    // Matches plain memo placed right after the "Số dư ... VND." segment
    private val AFTER_BALANCE_MEMO_REGEX = Regex(
        """(?:số dư(?:\s+hiện tại|\s+mới|\s+khả dụng|\s+cuối)?|sd)\s*[:\-]?\s*[+-]?\s*(?:(?:VND|VNĐ)\s*)?\d[\d.,]*\s*(?:VND|VNĐ|đ|đồng)?\s*[.|;:\-]\s*(.+)""",
        RegexOption.IGNORE_CASE
    )

    private val WALLET_FROM_REGEX = Regex(
        """\btừ\s+([^\n.,;|]{2,40})""",
        RegexOption.IGNORE_CASE
    )

    private val TRAILING_SEGMENT_REGEX = Regex(
        """\s*(?:\||\.?\s*(?:số dư|sd\b|số tiền còn lại|thời gian|lúc\s+\d|vào lúc|mã gd|mã giao dịch|trace|ft\d)).*$""",
        RegexOption.IGNORE_CASE
    )

    private val LEADING_CODE_REGEX = Regex(
        """^(?:(?:REF|FT|IBFT|MBVCB|VCB|GD|TRACE|NAPAS)[A-Z0-9._-]{2,}[\s.;:\-]+)+""",
        RegexOption.IGNORE_CASE
    )

    // Strips balance clauses like "Số dư hiện tại 15,000,000 VND", "SD: 25,000,000VND", "Số dư: VND 5,000,000"
    // without touching "Số dư TK VCB 1018006758 +2,000 VND".
    private val BALANCE_CLAUSE_REGEX = Regex(
        """(?:số dư(?:\s+hiện tại|\s+mới|\s+khả dụng|\s+cuối|\s+sau gd)?|sd|balance)\s*[:\-]?\s*[+-]?\s*(?:(?:VND|VNĐ)\s*)?\d[\d.,]*\s*(?:VND|VNĐ|đ|đồng)?""",
        RegexOption.IGNORE_CASE
    )

    // Normalizes currency for natural Vietnamese TTS pronunciation
    private val CURRENCY_TOKEN_REGEX = Regex(
        """([+-])?\s*(\d{1,3}(?:,\d{3})+|\d{1,3}(?:\.\d{3})+|\d+)\s*(VND|VNĐ|đ)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )

    private const val MAX_NOTE_CHARS = 120

    enum class Direction { CREDIT, DEBIT, UNKNOWN }
    private data class ParsedAmount(val direction: Direction, val digits: String)

    fun isCreditTransaction(rawTitle: String?, rawBody: String?): Boolean {
        val amount = extractAmount(
            rawTitle?.trim().orEmpty(),
            rawBody?.trim().orEmpty(),
            allowLooseCurrency = true
        ) ?: return false
        return amount.direction == Direction.CREDIT
    }

    fun isDebitTransaction(rawTitle: String?, rawBody: String?): Boolean {
        val amount = extractAmount(
            rawTitle?.trim().orEmpty(),
            rawBody?.trim().orEmpty(),
            allowLooseCurrency = true
        ) ?: return false
        return amount.direction == Direction.DEBIT
    }

    fun isKnownBankPackage(packageName: String): Boolean {
        if (packageName in BANK_PACKAGES) return true
        val lower = packageName.lowercase()
        return lower.contains("vib") && lower.contains("myvib") ||
            lower.contains("vietcombank") ||
            lower.contains("digibank") ||
            lower.contains("mbmobile") ||
            lower.contains("techcombank") ||
            lower.contains("vietinbank") ||
            lower.contains("agribank") ||
            lower.contains("sacombank") ||
            lower.contains("vpbank") ||
            lower.contains("tpbank") ||
            lower.contains("hdbank")
    }

    /**
     * Returns true when this notification looks like a bank/e-wallet transaction alert
     * so Important bank apps automatically speak the transfer amount without extra setup.
     */
    fun looksLikeBankTransaction(
        packageName: String,
        rawTitle: String?,
        rawBody: String?
    ): Boolean {
        val title = rawTitle?.trim().orEmpty()
        val body = rawBody?.trim().orEmpty()
        if (title.isEmpty() && body.isEmpty()) return false

        val isBank = isKnownBankPackage(packageName) || run {
            val lower = "$title $body".lowercase()
            BANK_KEYWORDS.any { lower.contains(it) } ||
                lower.contains("vnd") ||
                lower.contains("vnđ")
        }
        if (!isBank) return false
        return extractAmount(title, body, allowLooseCurrency = isKnownBankPackage(packageName) || hasBankKeyword(title, body)) != null
    }

    /**
     * Builds spoken Vietnamese for a bank/wallet notification according to [style].
     * Returns null if no monetary amount was found.
     */
    fun formatBankSpeech(
        appName: String,
        rawTitle: String?,
        rawBody: String?,
        style: BankStyle = BankStyle.AMOUNT_AND_NOTE
    ): String? {
        val title = rawTitle?.trim().orEmpty()
        val body = rawBody?.trim().orEmpty()
        val combined = listOf(title, body).filter { it.isNotEmpty() }.joinToString(". ")
        if (combined.isEmpty()) return null

        val amount = extractAmount(title, body, allowLooseCurrency = true) ?: return null
        val spokenAmount = formatVietnameseNumber(amount.digits)

        val actionPhrase = when (amount.direction) {
            Direction.CREDIT -> "Bạn đã nhận $spokenAmount đồng"
            Direction.DEBIT -> "Đã trừ $spokenAmount đồng"
            Direction.UNKNOWN -> "Biến động $spokenAmount đồng"
        }

        if (style == BankStyle.AMOUNT_ONLY) {
            return actionPhrase
        }

        if (style == BankStyle.AMOUNT_WITH_APP) {
            return "$appName: $actionPhrase"
        }

        val note = extractTransferNote(body) ?: extractTransferNote(title)
        val rawSender = extractWalletSender(combined)
        val sender = rawSender?.takeIf { s ->
            note == null || !note.contains(s, ignoreCase = true)
        }

        return buildString {
            append(appName)
            append(": ")
            append(actionPhrase)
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

    private fun hasBankKeyword(title: String, body: String): Boolean {
        val lower = "$title $body".lowercase()
        return BANK_KEYWORDS.any { lower.contains(it) }
    }

    private fun extractAmount(
        title: String,
        body: String,
        allowLooseCurrency: Boolean
    ): ParsedAmount? {
        // 1. Check signed amount in title first (e.g., Techcombank "+ 350,000 VND")
        findSignedAmount(title)?.let { return it }

        // Strip balance clauses before inspecting body so total balance is never selected.
        val bodyNoBalance = BALANCE_CLAUSE_REGEX.replace(body, " ")

        // 2. Check signed amount in body (VCB, MB Bank, BIDV, etc.)
        findSignedAmount(bodyNoBalance)?.let { return it }

        val combinedNoBalance = "$title. $bodyNoBalance"

        // 3. Check Vietnamese credit/debit verbs ("vừa tăng 10,000 VND", "nhận được 200.000đ", "ghi có 50,000 VND")
        VERB_AMOUNT_REGEX.find(combinedNoBalance)?.let { m ->
            val verb = m.groupValues[1].lowercase()
            val num = m.groupValues[2]
            val direction = if (CREDIT_KEYWORDS.any { verb.contains(it) }) {
                Direction.CREDIT
            } else {
                Direction.DEBIT
            }
            return ParsedAmount(direction = direction, digits = num)
        }

        // 4. Check labelled amount ("Số tiền: 50,000 VND", "GD: 100,000 VND")
        LABELLED_AMOUNT_REGEX.find(combinedNoBalance)?.let { m ->
            val sign = m.groupValues[1]
            val num = m.groupValues[2]
            val direction = when (sign) {
                "+" -> Direction.CREDIT
                "-" -> Direction.DEBIT
                else -> inferDirectionFromContext(combinedNoBalance)
            }
            return ParsedAmount(direction = direction, digits = num)
        }

        // 5. Last resort for confirmed bank notifications: find first VND amount (after balance removal)
        if (allowLooseCurrency) {
            val match = ANY_CURRENCY_AFTER_REGEX.find(bodyNoBalance)
                ?: ANY_CURRENCY_BEFORE_REGEX.find(bodyNoBalance)
                ?: ANY_CURRENCY_AFTER_REGEX.find(title)
                ?: ANY_CURRENCY_BEFORE_REGEX.find(title)
            if (match != null) {
                return ParsedAmount(
                    direction = inferDirectionFromContext(combinedNoBalance),
                    digits = match.groupValues[1]
                )
            }
        }

        return null
    }

    private fun findSignedAmount(text: String): ParsedAmount? {
        if (text.isEmpty()) return null
        val match = SIGNED_AMOUNT_UNIT_AFTER_REGEX.find(text)
            ?: SIGNED_AMOUNT_UNIT_BEFORE_REGEX.find(text)
            ?: SIGNED_AMOUNT_PLAIN_REGEX.find(text)
            ?: return null
        val sign = match.groupValues[1]
        val digits = match.groupValues[2]
        return ParsedAmount(
            direction = if (sign == "+") Direction.CREDIT else Direction.DEBIT,
            digits = digits
        )
    }

    private fun inferDirectionFromContext(text: String): Direction {
        val lower = text.lowercase()
        val hasCredit = CREDIT_KEYWORDS.any { lower.contains(it) }
        val hasDebit = DEBIT_KEYWORDS.any { lower.contains(it) }
        return when {
            hasCredit && !hasDebit -> Direction.CREDIT
            hasDebit && !hasCredit -> Direction.DEBIT
            else -> Direction.UNKNOWN
        }
    }

    private fun extractTransferNote(text: String): String? {
        if (text.isEmpty()) return null

        val rawNote = NOTE_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?: REF_MEMO_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?: AFTER_BALANCE_MEMO_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?: return null

        var cleaned = TRAILING_SEGMENT_REGEX.replace(rawNote, "")
        cleaned = LEADING_CODE_REGEX.replace(cleaned, "")
        cleaned = cleaned.replace('|', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '.', '-', ':', ';', ',')

        if (cleaned.length < 2 || cleaned.none { it.isLetter() }) return null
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
        val lower = sender.lowercase()
        if (lower.startsWith("tài khoản") || lower.startsWith("tk ") || sender.first().isDigit()) {
            return null
        }
        return sender
    }

    /**
     * Converts "10,000" or "250000" into dot-grouped "10.000" / "250.000", which Google vi-VN TTS
     * reads naturally as "mười nghìn" / "hai trăm năm mươi nghìn".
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
