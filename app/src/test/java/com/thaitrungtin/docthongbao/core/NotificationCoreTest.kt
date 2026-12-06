package com.thaitrungtin.docthongbao.core

import com.thaitrungtin.docthongbao.data.AppPriority
import com.thaitrungtin.docthongbao.data.ImportantReadMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCoreTest {

    @Test
    fun zaloImportantSenderFormatsExactlyAsRequested() {
        val payload = NotificationPayload(
            packageName = "com.zing.zalo",
            rawAppName = "Zalo",
            customAlias = null,
            title = "Nguyễn Văn A",
            text = "Chiều nay đi cafe không?",
            category = "msg"
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertEquals("Zalo: Nguyễn Văn A vừa gửi tin nhắn", spoken)
    }

    @Test
    fun zaloImportantStripsTrailingMessageCountInTitle() {
        val payload = NotificationPayload(
            packageName = "com.zing.zalo",
            rawAppName = "Zalo",
            customAlias = null,
            title = "Nguyễn Văn A (3 tin nhắn)",
            text = "Alo alo",
            category = null
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertEquals("Zalo: Nguyễn Văn A vừa gửi tin nhắn", spoken)
    }

    @Test
    fun zaloAggregateTitleDoesNotAppendVuaGuiTinNhan() {
        val payload = NotificationPayload(
            packageName = "com.zing.zalo",
            rawAppName = "Zalo",
            customAlias = null,
            title = "3 tin nhắn mới",
            text = "Từ 2 cuộc trò chuyện",
            category = "msg"
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertEquals("Zalo: 3 tin nhắn mới", spoken)
    }

    @Test
    fun normalAppSpeaksBriefAppNameOnly() {
        val payload = NotificationPayload(
            packageName = "com.fpt.app",
            rawAppName = "FPT Play - Truyền hình & Phim",
            customAlias = null,
            title = "Khuyến mãi gói VIP",
            text = "Giảm 50% hôm nay",
            category = null
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.NORMAL,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertEquals("Thông báo từ FPT Play", spoken)
    }

    @Test
    fun customAliasOverridesCleanedAppName() {
        val payload = NotificationPayload(
            packageName = "com.fpt.app",
            rawAppName = "FPT Play - Truyền hình & Phim",
            customAlias = "FPT",
            title = "Khuyến mãi",
            text = "Chi tiết",
            category = null
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.NORMAL,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertEquals("Thông báo từ FPT", spoken)
    }

    @Test
    fun nonMessagingImportantAppSpeaksAppAndTitleNaturally() {
        val payload = NotificationPayload(
            packageName = "com.VCB",
            rawAppName = "VCB Digibank",
            customAlias = "Vietcombank",
            title = "Biến động số dư",
            text = "+500,000 VND",
            category = null
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertEquals("Vietcombank: Biến động số dư", spoken)
    }

    @Test
    fun importantTitleAndBodyStripsUrlsAndEmojis() {
        val payload = NotificationPayload(
            packageName = "com.zing.zalo",
            rawAppName = "Zalo",
            customAlias = null,
            title = "Zalo: Trần B 😀",
            text = "Xem link này nhé https://example.com/abc 🔥",
            category = "msg"
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.TITLE_AND_BODY
        )

        assertEquals("Zalo: Trần B. Xem link này nhé", spoken)
    }

    @Test
    fun mutedPriorityReturnsNull() {
        val payload = NotificationPayload(
            packageName = "com.shopee.vn",
            rawAppName = "Shopee",
            customAlias = null,
            title = "Flash sale",
            text = "Mua ngay",
            category = null
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.MUTED,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertNull(spoken)
    }

    @Test
    fun filterSkipsSystemNoiseButAllowsExplicitUserOverride() {
        val base = FilterInput(
            packageName = "com.zing.zalo",
            ownPackageName = "com.thaitrungtin.docthongbao",
            isOngoing = false,
            isForegroundService = false,
            isGroupSummary = false,
            hasProgress = false,
            category = "msg",
            importance = NotificationFilter.IMPORTANCE_DEFAULT,
            explicitPriority = AppPriority.IMPORTANT
        )
        assertNull(NotificationFilter.skipReason(base))

        assertNotNull(NotificationFilter.skipReason(base.copy(isOngoing = true)))
        assertNotNull(NotificationFilter.skipReason(base.copy(isGroupSummary = true)))
        assertNotNull(NotificationFilter.skipReason(base.copy(hasProgress = true)))
        assertNotNull(NotificationFilter.skipReason(base.copy(importance = 2)))
        assertNotNull(NotificationFilter.skipReason(base.copy(packageName = base.ownPackageName)))

        val systemDefault = base.copy(packageName = "com.android.vending", explicitPriority = null)
        assertNotNull(NotificationFilter.skipReason(systemDefault))
        assertNull(NotificationFilter.skipReason(systemDefault.copy(explicitPriority = AppPriority.NORMAL)))
    }

    @Test
    fun quietHoursHandlesOvernightAndDaytimeWindows() {
        val startOvernight = 22 * 60
        val endOvernight = 7 * 60
        assertTrue(NotificationFilter.isWithinQuietHours(22 * 60, startOvernight, endOvernight))
        assertTrue(NotificationFilter.isWithinQuietHours(23 * 60 + 30, startOvernight, endOvernight))
        assertTrue(NotificationFilter.isWithinQuietHours(2 * 60, startOvernight, endOvernight))
        assertTrue(NotificationFilter.isWithinQuietHours(6 * 60 + 59, startOvernight, endOvernight))
        assertFalse(NotificationFilter.isWithinQuietHours(7 * 60, startOvernight, endOvernight))
        assertFalse(NotificationFilter.isWithinQuietHours(15 * 60, startOvernight, endOvernight))
        assertFalse(NotificationFilter.isWithinQuietHours(21 * 60 + 59, startOvernight, endOvernight))

        val startDay = 12 * 60
        val endDay = 13 * 60 + 30
        assertTrue(NotificationFilter.isWithinQuietHours(12 * 60 + 15, startDay, endDay))
        assertFalse(NotificationFilter.isWithinQuietHours(14 * 60, startDay, endDay))
    }

    @Test
    fun deduplicatorCooldownSeparatesSendersForImportantAndGroupsForNormal() {
        val dedup = NotificationDeduplicator()
        val cooldown = 8_000L

        assertTrue(dedup.shouldAllow("com.zing.zalo", "Nguyễn Văn A", AppPriority.IMPORTANT, cooldown, 10_000L))
        // Same sender within 8s -> blocked
        assertFalse(dedup.shouldAllow("com.zing.zalo", "Nguyễn Văn A", AppPriority.IMPORTANT, cooldown, 13_000L))
        // Different sender on same Important app -> allowed
        assertTrue(dedup.shouldAllow("com.zing.zalo", "Trần Thị B", AppPriority.IMPORTANT, cooldown, 13_500L))
        // Original sender after 8s -> allowed again
        assertTrue(dedup.shouldAllow("com.zing.zalo", "Nguyễn Văn A", AppPriority.IMPORTANT, cooldown, 18_500L))

        // Normal app groups regardless of title
        assertTrue(dedup.shouldAllow("com.fpt.app", "Tin 1", AppPriority.NORMAL, cooldown, 20_000L))
        assertFalse(dedup.shouldAllow("com.fpt.app", "Tin 2", AppPriority.NORMAL, cooldown, 23_000L))
        assertTrue(dedup.shouldAllow("com.fpt.app", "Tin 3", AppPriority.NORMAL, cooldown, 29_000L))
    }

    @Test
    fun updateParserReadsValidVersionJsonAndRejectsInvalid() {
        val json = """
            {
              "versionCode": 2,
              "versionName": "1.1.0",
              "apkUrl": "https://raw.githubusercontent.com/ThaiTrungTin/appdienthoai/main/release/DocThongBao-latest.apk",
              "notes": "Tu khoi chay\nGiu dich vu ben bi"
            }
        """.trimIndent()

        val parsed = UpdateParser.parseVersionJson(json)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.versionCode)
        assertEquals("1.1.0", parsed.versionName)
        assertTrue(parsed.apkUrl.startsWith("https://"))
        assertTrue(parsed.notes.contains("Giu dich vu ben bi"))

        assertNull(UpdateParser.parseVersionJson("""{"versionCode": 2}"""))
        assertNull(UpdateParser.parseVersionJson("""{"versionCode": 2, "versionName": "1.1", "apkUrl": "http://insecure"}"""))
    }
}
