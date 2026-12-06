package com.thaitrungtin.docthongbao.data

enum class AppPriority(val code: Int) {
    MUTED(0),
    NORMAL(1),
    IMPORTANT(2);

    companion object {
        fun fromCode(code: Int): AppPriority = entries.firstOrNull { it.code == code } ?: NORMAL
    }
}

/** General read mode for Important non-bank apps (Zalo, Messenger, SMS, etc.) or explicit per-app overrides. */
enum class ImportantReadMode(val code: Int) {
    /** Example: "Zalo: Nguyễn Văn A vừa gửi tin nhắn". */
    SENDER_MESSAGE(0),

    /** Example: "Zalo: Nguyễn Văn A". */
    TITLE_ONLY(1),

    /** Full notification text (up to 450 chars, reads EXTRA_BIG_TEXT completely). */
    TITLE_AND_BODY(2),

    /** Legacy / per-app bank override: amount + transfer note (hides total balance). */
    BANK_SMART(3),

    /** Legacy / per-app bank override: "Bạn đã nhận 10.000 đồng". */
    BANK_AMOUNT_ONLY(4),

    /** Legacy / per-app bank override: "VCB: Bạn đã nhận 10.000 đồng". */
    BANK_AMOUNT_WITH_APP(5);

    companion object {
        fun fromCode(code: Int): ImportantReadMode =
            entries.firstOrNull { it.code == code } ?: SENDER_MESSAGE
    }
}

/** Dedicated read style for all bank & e-wallet balance-change notifications. */
enum class BankReadStyle(val code: Int) {
    /** "Bạn đã nhận 10.000 đồng" / "Đã trừ 10.000 đồng" */
    AMOUNT_ONLY(0),

    /** "VCB: Bạn đã nhận 10.000 đồng" / "VCB: Đã trừ 10.000 đồng" */
    AMOUNT_WITH_APP(1),

    /** "VCB: Bạn đã nhận 10.000 đồng. Nội dung: ..." (hides total balance) */
    AMOUNT_AND_NOTE(2),

    /** Full notification text (up to 450 chars, normalized VND -> đồng) */
    FULL_BODY(3);

    companion object {
        fun fromCode(code: Int): BankReadStyle =
            entries.firstOrNull { it.code == code } ?: AMOUNT_ONLY
    }
}

enum class AudioChannelMode(val code: Int) {
    MEDIA(0),
    NOTIFICATION(1);

    companion object {
        fun fromCode(code: Int): AudioChannelMode =
            entries.firstOrNull { it.code == code } ?: MEDIA
    }
}
