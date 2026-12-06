package com.thaitrungtin.docthongbao.data

enum class AppPriority(val code: Int) {
    MUTED(0),
    NORMAL(1),
    IMPORTANT(2);

    companion object {
        fun fromCode(code: Int): AppPriority = entries.firstOrNull { it.code == code } ?: NORMAL
    }
}

enum class ImportantReadMode(val code: Int) {
    /** Example: "Zalo: Nguyễn Văn A vừa gửi tin nhắn" (or "App: Tiêu đề" for non-chat apps). */
    SENDER_MESSAGE(0),

    /** Example: "Zalo: Nguyễn Văn A". */
    TITLE_ONLY(1),

    /** Full notification text (up to 450 chars, reads EXTRA_BIG_TEXT completely). */
    TITLE_AND_BODY(2),

    /** Smart bank/transfer mode: reads +amount/-amount and transfer note while hiding total balance & account number. */
    BANK_SMART(3);

    companion object {
        fun fromCode(code: Int): ImportantReadMode =
            entries.firstOrNull { it.code == code } ?: SENDER_MESSAGE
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
