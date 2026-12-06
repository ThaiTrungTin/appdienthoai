package com.thaitrungtin.docthongbao.core

/**
 * Parses Vietnamese bank & e-wallet balance-change notifications (VCB, VIB/MyVIB 2.0, MB Bank,
 * Techcombank, BIDV, VietinBank, ACB, TPBank, VPBank, Agribank, Sacombank, MoMo, ZaloPay, etc.)
 * into clean spoken Vietnamese with multiple verbosity levels while hiding total account balance.
 */
object BankNotificationParser {

    enum class BankStyle {
        /** "Bạn đã nhận 10.000 đồng" / "Đã trừ 10.000 đồng" */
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
        "nhận tiền",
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

    // Real Vietnamese currency amounts never start with '0' (prevents matching phone numbers like 0364605514).
    private const val NUM_GROUP = """[1-9]\d{0,2}(?:[.,]\d{3})+|[1-9]\d*"""
    private const val NUM_GROUP_4PLUS = """[1-9]\d{0,2}(?:[.,]\d{3})+|[1-9]\d{3,}"""
    // Includes BOTH keyboard 'đ' (U+0111) AND currency sign '₫' (U+20AB used by MoMo / Java vi-VN NumberFormat)
    private const val CURRENCY_UNIT = """VND|VNĐ|đồng|đ|₫"""

    // 1. Signed amount WITH explicit currency unit: "+2,000 VND", "- 120.000₫", "VND +10,000"
    private val SIGNED_AMOUNT_UNIT_AFTER_REGEX = Regex(
        """([+-])\s*($NUM_GROUP)\s*(?:$CURRENCY_UNIT|d(?![\p{L}\p{N}]))""",
        RegexOption.IGNORE_CASE
    )
    private val SIGNED_AMOUNT_UNIT_BEFORE_REGEX = Regex(
        """(?:VND|VNĐ|đ|₫)\s*([+-])\s*($NUM_GROUP)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )

    // 2. Verb before amount: "vừa tăng 10,000 VND", "nhận được 200.000₫", "ghi có VND 250,000", "vừa giảm 20,000 VND"
    private val VERB_AMOUNT_REGEX = Regex(
        """(nhận được|vừa nhận|đã nhận|nhận tiền|nhận|được cộng|cộng thêm|cộng|vừa tăng|tăng thêm|tăng|ghi có|chuyển vào|nạp thành công|nạp tiền|vừa giảm|giảm|ghi nợ|bị trừ|đã trừ|trừ|thanh toán|đã chuyển|chuyển đi|rút tiền|rút|chi tiêu)\s+(?:(?:số tiền|khoản tiền|tiền|chuyển khoản|thêm|vào|tài khoản|tk)\s+){0,3}(?:(?:VND|VNĐ|₫)\s*)?($NUM_GROUP)(?:\s*(?:$CURRENCY_UNIT|d(?![\p{L}\p{N}])))?""",
        RegexOption.IGNORE_CASE
    )

    // 3. Labelled amount (colon optional, e.g. MoMo "Số tiền 2.000 ₫", VIB "Số tiền giao dịch: 150,000 VND")
    private val LABELLED_AMOUNT_REGEX = Regex(
        """(?:số tiền(?:\s+giao dịch|\s+chuyển)?|giá trị(?:\s+giao dịch)?|biến động|giao dịch|gd|ps|amount)\s*[:\-]?\s*(?:(?:VND|VNĐ|₫)\s*)?([+-])?\s*($NUM_GROUP)\s*(?:$CURRENCY_UNIT)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
    private val LABELLED_AMOUNT_COLON_REGEX = Regex(
        """(?:số tiền(?:\s+giao dịch|\s+chuyển)?|giá trị(?:\s+giao dịch)?|biến động|giao dịch|gd|ps|amount)\s*[:\-]\s*([+-])?\s*($NUM_GROUP_4PLUS)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )

    // 4. Signed plain amount without currency unit: requires sign directly attached to non-zero digit
    // (e.g. "+10,000", "-50.000") so hyphens like "NAME - 0364605514" or "ORDER - 2026" NEVER match.
    private val SIGNED_AMOUNT_PLAIN_REGEX = Regex(
        """(?<![\p{L}\p{N}])([+-])($NUM_GROUP_4PLUS)(?![\p{L}\p{N}])"""
    )

    // 5. Last-resort explicit currency token after stripping memos & balance clauses: "2.000 ₫", "10,000 VND", "VND 10,000"
    private val ANY_CURRENCY_AFTER_REGEX = Regex(
        """($NUM_GROUP)\s*(?:$CURRENCY_UNIT)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
    private val ANY_CURRENCY_BEFORE_REGEX = Regex(
        """(?:VND|VNĐ|₫)\s*($NUM_GROUP)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )

    // Strips transfer memo / quoted message BEFORE extracting money amount so phone numbers or
    // random numbers inside customer messages (e.g., `kèm lời nhắn: "TIN - 0364605514"`) are ignored.
    private val MEMO_TAIL_REGEX = Regex(
        """(?:,?\s*kèm\s+lời nhắn|\blời nhắn|\bnội dung(?:\s+chuyển tiền|\s+giao dịch)?|\bnd|\bghi chú|\bcontent|\bremark|\bref)\s*[:\-].*$""",
        RegexOption.IGNORE_CASE
    )
    private val QUOTED_SEGMENT_REGEX = Regex(""""[^"]*"""")

    // Matches transfer note/memo sections like "kèm lời nhắn: ...", "ND: ...", "Nội dung: ..."
    private val NOTE_REGEX = Regex(
        """(?:(?:kèm\s+)?lời nhắn|nội dung(?:\s+chuyển tiền|\s+giao dịch)?|nd|ghi chú|content|remark|mô tả)\s*[:\-]\s*(.+)""",
        RegexOption.IGNORE_CASE
    )

    // Matches VCB-style reference memo with or without "Ref"
    private val REF_MEMO_REGEX = Regex(
        """(?:\bref\b\s*[:.]?\s*)?(?:MBVCB|VCB|IBFT|NAPAS)[A-Z0-9._-]*\.\d{3,}\.(.+)""",
        RegexOption.IGNORE_CASE
    )

    // Matches plain memo placed right after the "Số dư ... VND." segment
    private val AFTER_BALANCE_MEMO_REGEX = Regex(
        """(?:số dư(?:\s+hiện tại|\s+mới|\s+khả dụng|\s+cuối)?|sd)\s*[:\-]?\s*[+-]?\s*(?:(?:VND|VNĐ|₫)\s*)?\d[\d.,]*\s*(?:$CURRENCY_UNIT)?\s*[.|;:\-]\s*(.+)""",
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

    // Strips balance clauses like "Số dư hiện tại 15,000,000 VND", "SD: 25,000,000VND"
    // without touching "Số dư TK VCB 1018006758 +2,000 VND".
    private val BALANCE_CLAUSE_REGEX = Regex(
        """(?:số dư(?:\s+hiện tại|\s+mới|\s+khả dụng|\s+cuối|\s+sau gd)?|sd|balance)\s*[:\-]?\s*[+-]?\s*(?:(?:VND|VNĐ|₫)\s*)?\d[\d.,]*\s*(?:$CURRENCY_UNIT)?""",
        RegexOption.IGNORE_CASE
    )

    // Normalizes currency for natural Vietnamese TTS pronunciation
    private val CURRENCY_TOKEN_REGEX = Regex(
        """([+-])?\s*($NUM_GROUP)\s*(VND|VNĐ|đ|₫)(?![\p{L}\p{N}])""",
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
     * Returns true when this notification looks like a bank/e-wallet transaction alert.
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
                lower.contains("vnđ") ||
                lower.contains("₫")
        }
        if (!isBank) return false
        return extractAmount(
            title,
            body,
            allowLooseCurrency = isKnownBankPackage(packageName) || hasBankKeyword(title, body)
        ) != null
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
        val rawSender = extractWalletSender(title) ?: extractWalletSender(stripMemoAndQuotes(body))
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

    private fun stripMemoAndQuotes(text: String): String {
        var cleaned = MEMO_TAIL_REGEX.replace(text, " ")
        cleaned = QUOTED_SEGMENT_REGEX.replace(cleaned, " ")
        return cleaned
    }

    private fun extractAmount(
        title: String,
        body: String,
        allowLooseCurrency: Boolean
    ): ParsedAmount? {
        // Strip total-balance clauses and customer memo/quotes BEFORE scanning for money amount
        // so account balances or phone numbers like "- 0364605514" inside memos never pollute amount.
        val bodyCore = BALANCE_CLAUSE_REGEX.replace(stripMemoAndQuotes(body), " ")
        val titleCore = stripMemoAndQuotes(title)
        val combinedCore = "$titleCore. $bodyCore"

        // 1. Signed amount WITH explicit currency unit (highest confidence: "+2,000 VND", "-120.000đ")
        findSignedAmountWithUnit(titleCore)?.let { return it }
        findSignedAmountWithUnit(bodyCore)?.let { return it }

        // 2. Explicit labelled amount WITH currency unit (e.g. MoMo "Số tiền 2.000 đ", VIB "Số tiền giao dịch: 150,000 VND")
        LABELLED_AMOUNT_REGEX.find(combinedCore)?.let { m ->
            val sign = m.groupValues[1]
            val num = m.groupValues[2]
            val direction = when (sign) {
                "+" -> Direction.CREDIT
                "-" -> Direction.DEBIT
                else -> inferDirectionFromContext(combinedCore)
            }
            return ParsedAmount(direction = direction, digits = num)
        }

        // 3. Vietnamese credit/debit verbs ("vừa tăng 10,000 VND", "nhận được 200.000đ", "ghi có VND 250,000")
        VERB_AMOUNT_REGEX.find(combinedCore)?.let { m ->
            val verb = m.groupValues[1].lowercase()
            val num = m.groupValues[2]
            val direction = if (CREDIT_KEYWORDS.any { verb.contains(it) }) {
                Direction.CREDIT
            } else {
                Direction.DEBIT
            }
            return ParsedAmount(direction = direction, digits = num)
        }

        // 4. Explicit labelled amount with colon without unit ("GD: +50,000")
        LABELLED_AMOUNT_COLON_REGEX.find(combinedCore)?.let { m ->
            val sign = m.groupValues[1]
            val num = m.groupValues[2]
            val direction = when (sign) {
                "+" -> Direction.CREDIT
                "-" -> Direction.DEBIT
                else -> inferDirectionFromContext(combinedCore)
            }
            return ParsedAmount(direction = direction, digits = num)
        }

        // 5. Tightly attached signed plain amount without unit ("+10,000", "-50.000"; never "- 0364605514")
        findSignedAmountPlain(titleCore)?.let { return it }
        findSignedAmountPlain(bodyCore)?.let { return it }

        // 6. Last resort for confirmed bank/wallet alerts: any explicit VND/đ currency amount in core text
        if (allowLooseCurrency) {
            val match = ANY_CURRENCY_AFTER_REGEX.find(bodyCore)
                ?: ANY_CURRENCY_BEFORE_REGEX.find(bodyCore)
                ?: ANY_CURRENCY_AFTER_REGEX.find(titleCore)
                ?: ANY_CURRENCY_BEFORE_REGEX.find(titleCore)
            if (match != null) {
                return ParsedAmount(
                    direction = inferDirectionFromContext(combinedCore),
                    digits = match.groupValues[1]
                )
            }
        }

        return null
    }

    private fun findSignedAmountWithUnit(text: String): ParsedAmount? {
        if (text.isEmpty()) return null
        val match = SIGNED_AMOUNT_UNIT_AFTER_REGEX.find(text)
            ?: SIGNED_AMOUNT_UNIT_BEFORE_REGEX.find(text)
            ?: return null
        val sign = match.groupValues[1]
        val digits = match.groupValues[2]
        return ParsedAmount(
            direction = if (sign == "+") Direction.CREDIT else Direction.DEBIT,
            digits = digits
        )
    }

    private fun findSignedAmountPlain(text: String): ParsedAmount? {
        if (text.isEmpty()) return null
        val match = SIGNED_AMOUNT_PLAIN_REGEX.find(text) ?: return null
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
            .trim(' ', '.', '-', ':', ';', ',', '"', '\'')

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
